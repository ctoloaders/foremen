package com.foremen.service.messagetemplate;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;

import com.foremen.dao.MessageTemplateDao;
import com.foremen.dao.model.MessageTemplateEntity;

import lombok.extern.slf4j.Slf4j;

/**
 * FOR-05-07c (Requirements 8.2-8.5, 16.3-16.5): single source of notification wording.
 *
 * <p>Rendering is plain {@code {{name}}} substitution: no expressions, no HTML, no MessageFormat (so
 * apostrophes in Polish and Russian texts are safe). Templates are cached in memory by key and the
 * cache is evicted on update ({@link #evict(String)} / {@link #evictAll()}).
 */
@Slf4j
@Service
public class MessageTemplateService {

    /** Key of the fallback template used when a type has no template or rendering fails (R8.3). */
    public static final String GENERIC_KEY = "notification.generic";

    /** Key of the e-mail subject prefix template. */
    public static final String EMAIL_SUBJECT_PREFIX_KEY = "notification.email.subjectPrefix";

    /** Maximum length of one template text (R17.3). */
    public static final int MAX_TEXT_LENGTH = 900;

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([A-Za-z][A-Za-z0-9_]*)\\s*\\}\\}");

    /** Last-resort texts when even {@code notification.generic} is absent from the database. */
    private static final String HARD_GENERIC_RU = "Новое уведомление";
    private static final String HARD_GENERIC_PL = "Nowe powiadomienie";

    /** Immutable cache value; the entity itself is never cached (no lazy/detached state). */
    public record Template(String key, String textRu, String textPl, List<String> allowedParams,
                           boolean whatsappSync) {

        public String text(Locale locale) {
            return isPolish(locale) ? textPl : textRu;
        }
    }

    private final MessageTemplateDao dao;
    private final ConcurrentHashMap<String, Template> cache = new ConcurrentHashMap<>();

    public MessageTemplateService(MessageTemplateDao dao) {
        this.dao = dao;
    }

    // ------------------------------------------------------------------ lookup

    /** Returns the template for {@code key} (cached), or empty when no row exists. */
    public Optional<Template> get(String key) {
        if (key == null || key.isBlank()) {
            return Optional.empty();
        }
        Template cached = cache.get(key);
        if (cached != null) {
            return Optional.of(cached);
        }
        Optional<Template> loaded = dao.findByKey(key).map(MessageTemplateService::toTemplate);
        loaded.ifPresent(t -> cache.put(key, t));
        return loaded;
    }

    /** Evicts one key; called after a template update (R16.4). */
    public void evict(String key) {
        if (key != null) {
            cache.remove(key);
        }
    }

    /** Evicts the whole cache. */
    public void evictAll() {
        cache.clear();
    }

    // --------------------------------------------------------------- rendering

    /**
     * Renders the template {@code key} in {@code locale} (PL for Polish, RU otherwise).
     *
     * @throws IllegalArgumentException when no template with this key exists
     */
    public String render(String key, Locale locale, Map<String, Object> params) {
        Template template = get(key)
                .orElseThrow(() -> new IllegalArgumentException("No message template for key " + key));
        return substitute(template.key(), template.text(locale), params);
    }

    /** Like {@link #render} but returns empty instead of throwing when the key is unknown. */
    public Optional<String> tryRender(String key, Locale locale, Map<String, Object> params) {
        return get(key).map(t -> substitute(t.key(), t.text(locale), params));
    }

    /**
     * Never throws and never returns blank (R8.3): a missing template, a blank result or any failure
     * falls back to {@code notification.generic}, with the type key logged at WARN.
     */
    public String renderSafe(String key, Locale locale, Map<String, Object> params) {
        try {
            String rendered = render(key, locale, params);
            if (rendered != null && !rendered.isBlank()) {
                return rendered;
            }
            log.warn("message template rendered blank, using generic key={}", key);
        } catch (RuntimeException ex) {
            log.warn("message template render failed, using generic key={} cause={}", key, ex.toString());
        }
        return genericText(locale);
    }

    private String genericText(Locale locale) {
        try {
            Optional<Template> generic = get(GENERIC_KEY);
            if (generic.isPresent() && !generic.get().text(locale).isBlank()) {
                return generic.get().text(locale);
            }
        } catch (RuntimeException ex) {
            log.warn("generic message template lookup failed cause={}", ex.toString());
        }
        return isPolish(locale) ? HARD_GENERIC_PL : HARD_GENERIC_RU;
    }

    private static String substitute(String key, String text, Map<String, Object> params) {
        if (text == null) {
            return "";
        }
        Matcher m = PLACEHOLDER.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String name = m.group(1);
            Object value = params == null ? null : params.get(name);
            if (value == null) {
                log.warn("message template placeholder has no value key={} placeholder={}", key, name);
            }
            m.appendReplacement(out, Matcher.quoteReplacement(value == null ? "" : String.valueOf(value)));
        }
        m.appendTail(out);
        return out.toString();
    }

    // -------------------------------------------------------- parser/validation

    /** Placeholder names in order of first appearance, without duplicates. */
    public static List<String> extractPlaceholders(String text) {
        Set<String> names = new LinkedHashSet<>();
        if (text != null) {
            Matcher m = PLACEHOLDER.matcher(text);
            while (m.find()) {
                names.add(m.group(1));
            }
        }
        return new ArrayList<>(names);
    }

    /** True when every {@code {{} is closed by a {@code }}} and no stray braces pair remains. */
    public static boolean hasBalancedBraces(String text) {
        if (text == null) {
            return true;
        }
        int depth = 0;
        for (int i = 0; i < text.length() - 1; i++) {
            String pair = text.substring(i, i + 2);
            if ("{{".equals(pair)) {
                if (depth > 0) {
                    return false;
                }
                depth++;
                i++;
            } else if ("}}".equals(pair)) {
                if (depth == 0) {
                    return false;
                }
                depth--;
                i++;
            }
        }
        return depth == 0;
    }

    /**
     * Validates an update (R17.3): both texts non-blank and at most {@value #MAX_TEXT_LENGTH}
     * characters, balanced {@code {{ }}}, every placeholder in {@code allowedParams}.
     *
     * @return violations; empty when valid
     */
    public List<Violation> validate(String textRu, String textPl, List<String> allowedParams) {
        List<Violation> violations = new ArrayList<>();
        checkText("ru", textRu, allowedParams, violations);
        checkText("pl", textPl, allowedParams, violations);
        return violations;
    }

    private static void checkText(String locale, String text, List<String> allowed, List<Violation> out) {
        if (text == null || text.isBlank()) {
            out.add(new Violation(locale, ViolationCode.BLANK, null));
            return;
        }
        if (text.length() > MAX_TEXT_LENGTH) {
            out.add(new Violation(locale, ViolationCode.TOO_LONG, null));
        }
        if (!hasBalancedBraces(text)) {
            out.add(new Violation(locale, ViolationCode.UNBALANCED, null));
        }
        List<String> allowedSafe = allowed == null ? List.of() : allowed;
        for (String name : extractPlaceholders(text)) {
            if (!allowedSafe.contains(name)) {
                out.add(new Violation(locale, ViolationCode.UNKNOWN_PLACEHOLDER, name));
            }
        }
    }

    /** Validation failure kinds. */
    public enum ViolationCode { BLANK, TOO_LONG, UNBALANCED, UNKNOWN_PLACEHOLDER }

    /** One validation failure; {@code detail} is the offending placeholder for UNKNOWN_PLACEHOLDER. */
    public record Violation(String locale, ViolationCode code, String detail) { }

    // ----------------------------------------------------------------- helpers

    private static boolean isPolish(Locale locale) {
        return locale != null && "pl".equalsIgnoreCase(locale.getLanguage());
    }

    private static Template toTemplate(MessageTemplateEntity e) {
        List<String> allowed = e.getAllowedParams() == null ? List.of() : List.copyOf(e.getAllowedParams());
        return new Template(e.getKey(), e.getTextRu(), e.getTextPl(), allowed, e.isWhatsappSync());
    }
}
