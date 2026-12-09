package com.foremen.service.messagetemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.foremen.dao.MessageTemplateDao;
import com.foremen.dao.MessageTemplateWhatsAppDao;
import com.foremen.dao.model.MessageTemplateEntity;
import com.foremen.dao.model.MessageTemplateWhatsAppEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.notification.channel.NotificationChannelExecutorConfig;
import com.foremen.service.notification.channel.NotificationChannelsProperties;
import com.foremen.service.notification.channel.WhatsAppTemplateStatus;

import lombok.extern.slf4j.Slf4j;

/**
 * FOR-05-07c (Requirement 18): keeps WhatsApp (Twilio Content) templates in step with the message
 * templates. Per template and locale it builds the WhatsApp text, hashes it, creates the Content
 * template, submits it for approval and refreshes pending statuses.
 *
 * <h2>WhatsApp rules applied by the text builder</h2>
 * Verified against the Twilio Content API documentation ("WhatsApp variable rules", errors 63021 and
 * 63040) before implementation:
 * <ul>
 *   <li>variables are positional and sequential ({@code {{1}}..{{n}}}, no skipped integers);</li>
 *   <li>the body must not start or end with a variable, and a variable followed only by punctuation
 *       still counts as the end: the builder always appends a static closing line;</li>
 *   <li>two variables must not be adjacent (separated by spaces only): a text with adjacent
 *       placeholders is rejected and recorded on its row, and a text ending with a placeholder gets a
 *       static "." before the tail variable;</li>
 *   <li>at least {@code 2x + 1} non-variable words for {@code x} variables (up to 100 variables): the
 *       static closing line supplies the padding, and the builder rejects a text that is still short;</li>
 *   <li>variable values must not contain line breaks (and Meta rejects tabs and runs of 4+ spaces):
 *       {@link #sanitizeVariable(String)} collapses all whitespace, so the body and link are sent on one
 *       line; a variable value is at most {@value #MAX_VARIABLE_LENGTH} characters (Twilio limit 1,600);</li>
 *   <li>a sample value is required for every variable at creation;</li>
 *   <li>the template body is at most 1,024 characters.</li>
 * </ul>
 *
 * <p>The service holds no long transaction: every Twilio call is followed by its own short DAO save, so
 * a failure on one template or locale is recorded on that row and never stops the others (R18.7).
 */
@Slf4j
@Service
public class WhatsAppTemplateSyncService {

    /** Locales synchronised for every template. */
    public static final List<String> LOCALES = List.of("ru", "pl");

    /** Longest value sent in one WhatsApp variable (Twilio allows 1,600, recommends under 250). */
    public static final int MAX_VARIABLE_LENGTH = 1000;

    /** WhatsApp limit of a template body. */
    static final int MAX_BODY_LENGTH = 1024;
    private static final int MAX_VARIABLES = 100;
    private static final int MAX_ERROR_LENGTH = 1000;
    /** Name of the variable that carries the notification body and link (last positional variable). */
    public static final String TAIL_VARIABLE = "_tail";

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([A-Za-z][A-Za-z0-9_]*)\\s*\\}\\}");
    private static final Pattern POSITIONAL = Pattern.compile("\\{\\{(\\d+)}}");
    private static final Pattern ADJACENT_VARIABLES = Pattern.compile("\\{\\{\\d+}}\\s*\\{\\{\\d+}}");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    /** Static closing line (never a variable): ends the body and supplies non-variable words. */
    private static final String CLOSING_RU = "Это автоматическое уведомление из системы Foremen";
    private static final String CLOSING_PL = "To automatyczne powiadomienie z systemu Foremen";
    private static final String LEADING = "Foremen: ";

    /** Built WhatsApp body and the ordered variable names ({@code [p1..pn, "_tail"]}). */
    public record WhatsAppText(String text, List<String> variableNames) { }

    /**
     * Result of a sync run.
     *
     * @param available {@code false} when Twilio is not configured (the run did nothing)
     * @param submitted versions created and submitted for approval
     * @param refreshed pending versions whose status was read from Twilio
     * @param failed    template/locale pairs or rows that recorded an error
     */
    public record SyncResult(boolean available, int submitted, int refreshed, int failed) {
        static SyncResult unavailable() {
            return new SyncResult(false, 0, 0, 0);
        }
    }

    /**
     * The newest approved version matching the template's current text.
     *
     * @param contentSid    Twilio Content SID ({@code HX...})
     * @param variableNames ordered variable names, the last being {@link #TAIL_VARIABLE}
     */
    public record ActiveVersion(String contentSid, int version, List<String> variableNames) { }

    private final MessageTemplateDao templateDao;
    private final MessageTemplateWhatsAppDao versionDao;
    private final TwilioContentGateway gateway;
    private final NotificationChannelsProperties properties;
    private final Executor executor;

    public WhatsAppTemplateSyncService(MessageTemplateDao templateDao, MessageTemplateWhatsAppDao versionDao,
                                       TwilioContentGateway gateway, NotificationChannelsProperties properties,
                                       @Qualifier(NotificationChannelExecutorConfig.EXECUTOR) Executor executor) {
        this.templateDao = templateDao;
        this.versionDao = versionDao;
        this.gateway = gateway;
        this.properties = properties;
        this.executor = executor;
    }

    /** True when Twilio credentials are configured (R18.7). */
    public boolean isAvailable() {
        return properties.twilio().credentialsPresent();
    }

    // ------------------------------------------------------------------ sync

    /** Syncs every template with {@code whatsapp_sync = true}, then refreshes pending versions. */
    public SyncResult syncAll() {
        if (!isAvailable()) {
            return SyncResult.unavailable();
        }
        Counters counters = new Counters();
        for (MessageTemplateEntity template : templateDao.findAll()) {
            if (template.isWhatsappSync()) {
                submitMissing(template, counters);
            }
        }
        refreshPending(counters);
        return counters.result();
    }

    /**
     * Syncs one template regardless of its {@code whatsapp_sync} flag (an explicit admin action), then
     * refreshes pending versions.
     *
     * @throws ForemenApiException 404 {@code error.messageTemplate.notFound} when the id is unknown
     */
    public SyncResult syncOne(Long templateId) {
        MessageTemplateEntity template = templateDao.findById(templateId)
                .orElseThrow(() -> new ForemenApiException(HttpStatus.NOT_FOUND, "error.messageTemplate.notFound"));
        if (!isAvailable()) {
            return SyncResult.unavailable();
        }
        Counters counters = new Counters();
        submitMissing(template, counters);
        refreshPending(counters);
        return counters.result();
    }

    /**
     * Entry point for the template update flow (R18.6 c): syncs the updated template in the background,
     * after the surrounding transaction commits (when there is one). Never throws and never blocks the
     * caller; a rejected task or a Twilio failure is only logged (and recorded on the version row).
     */
    public void syncAfterUpdate(Long templateId) {
        if (templateId == null) {
            return;
        }
        Runnable task = () -> {
            try {
                templateDao.findById(templateId).filter(MessageTemplateEntity::isWhatsappSync)
                        .ifPresent(t -> {
                            if (isAvailable()) {
                                Counters counters = new Counters();
                                submitMissing(t, counters);
                            }
                        });
            } catch (RuntimeException ex) {
                log.warn("WhatsApp template sync after update failed templateId={} cause={}", templateId, ex.toString());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatch(task, templateId);
                }
            });
        } else {
            dispatch(task, templateId);
        }
    }

    /**
     * Wires the admin update ({@link MessageTemplateUpdatedEvent}, published by
     * {@code MessageTemplateAdminService.update}) to the background sync (R18.6 c). Without this
     * listener the event had no consumer and an edited text was never resubmitted.
     */
    @EventListener
    public void onTemplateUpdated(MessageTemplateUpdatedEvent event) {
        if (event != null) {
            syncAfterUpdate(event.templateId());
        }
    }

    /** Refreshes the status of every {@code PENDING} version (scheduler entry point, R18.4 / R18.6 b). */
    public SyncResult refreshPending() {
        if (!isAvailable()) {
            return SyncResult.unavailable();
        }
        Counters counters = new Counters();
        refreshPending(counters);
        return counters.result();
    }

    private void dispatch(Runnable task, Long templateId) {
        try {
            executor.execute(task);
        } catch (RuntimeException ex) {
            log.warn("WhatsApp template sync after update not scheduled templateId={} cause={}", templateId, ex.toString());
        }
    }

    // ----------------------------------------------------------- submission

    private void submitMissing(MessageTemplateEntity template, Counters counters) {
        for (String locale : LOCALES) {
            try {
                submitLocale(template, locale, counters);
            } catch (RuntimeException ex) {
                counters.failed++;
                log.warn("WhatsApp template sync failed key={} locale={} cause={}", template.getKey(), locale, ex.toString());
            }
        }
    }

    private void submitLocale(MessageTemplateEntity template, String locale, Counters counters) {
        String raw = textOf(template, locale);
        WhatsAppText built = null;
        String buildError = null;
        try {
            built = buildWhatsAppText(raw, locale);
        } catch (IllegalArgumentException ex) {
            buildError = ex.getMessage();
        }
        String hash = sha256(built != null ? built.text() : "invalid:" + raw);

        MessageTemplateWhatsAppEntity row = versionDao
                .findByTemplateIdAndLocaleAndTextHash(template.getId(), locale, hash).orElse(null);
        if (row != null && !(row.getStatus() == WhatsAppTemplateStatus.UNKNOWN && row.getSubmittedAt() == null)) {
            return; // a version for this exact text already exists (R18.2): nothing to create
        }
        if (row == null) {
            row = new MessageTemplateWhatsAppEntity();
            row.setTemplate(template);
            row.setLocale(locale);
            row.setVersion(versionDao.findFirstByTemplateIdAndLocaleOrderByVersionDesc(template.getId(), locale)
                    .map(v -> v.getVersion() + 1).orElse(1));
            row.setTextHash(hash);
            row.setApprovalName(approvalName(template.getKey(), locale, row.getVersion()));
        }
        row.setStatus(WhatsAppTemplateStatus.UNKNOWN);

        if (built == null) {
            row.setRejectionReason(truncate(buildError));
            versionDao.save(row);
            counters.failed++;
            return;
        }
        row.setVariableNames(new ArrayList<>(built.variableNames()));
        try {
            if (row.getTwilioContentSid() == null) {
                String sid = gateway.createTextContent(row.getApprovalName(), locale, built.text(),
                        sampleVariables(built.variableNames()));
                row.setTwilioContentSid(sid);
                row.setRejectionReason(null);
                row = versionDao.save(row); // keep the SID even if the approval submit fails
            }
            gateway.submitWhatsAppApproval(row.getTwilioContentSid(), row.getApprovalName());
            row.setStatus(WhatsAppTemplateStatus.PENDING);
            row.setSubmittedAt(LocalDateTime.now());
            row.setRejectionReason(null);
            versionDao.save(row);
            counters.submitted++;
        } catch (RuntimeException ex) {
            row.setStatus(WhatsAppTemplateStatus.UNKNOWN);
            row.setRejectionReason(truncate(ex.getMessage() == null ? ex.toString() : ex.getMessage()));
            versionDao.save(row);
            counters.failed++;
            log.warn("WhatsApp template submit failed key={} locale={} cause={}", template.getKey(), locale, ex.toString());
        }
    }

    // -------------------------------------------------------------- refresh

    private void refreshPending(Counters counters) {
        for (MessageTemplateWhatsAppEntity row : versionDao.findByStatus(WhatsAppTemplateStatus.PENDING)) {
            if (row.getTwilioContentSid() == null) {
                continue;
            }
            try {
                TwilioContentGateway.ApprovalState state = gateway.fetchWhatsAppApproval(row.getTwilioContentSid());
                applyState(row, state);
                row.setCheckedAt(LocalDateTime.now());
                versionDao.save(row);
                counters.refreshed++;
            } catch (RuntimeException ex) {
                row.setRejectionReason(truncate("Status refresh failed: " + ex.getMessage()));
                row.setCheckedAt(LocalDateTime.now());
                versionDao.save(row);
                counters.failed++;
                log.warn("WhatsApp template status refresh failed sid={} cause={}", row.getTwilioContentSid(), ex.toString());
            }
        }
    }

    static void applyState(MessageTemplateWhatsAppEntity row, TwilioContentGateway.ApprovalState state) {
        String status = state == null || state.status() == null ? "pending" : state.status().toLowerCase(Locale.ROOT);
        switch (status) {
            case "approved" -> {
                row.setStatus(WhatsAppTemplateStatus.APPROVED);
                row.setRejectionReason(null);
            }
            case "rejected", "paused", "disabled" -> {
                row.setStatus(WhatsAppTemplateStatus.REJECTED);
                String reason = state.rejectionReason();
                row.setRejectionReason(truncate(reason == null || reason.isBlank() ? status : reason));
            }
            default -> {
                row.setStatus(WhatsAppTemplateStatus.PENDING);
                row.setRejectionReason(null);
            }
        }
    }

    // ------------------------------------------------- active version / send

    /**
     * The newest {@code APPROVED} version whose hash equals the hash of the template's current WhatsApp
     * text (R18.5). Empty when there is none, so the sender falls back to free-form text.
     */
    public Optional<ActiveVersion> activeVersion(String templateKey, String locale) {
        if (templateKey == null || locale == null) {
            return Optional.empty();
        }
        Optional<MessageTemplateEntity> template = templateDao.findByKey(templateKey);
        if (template.isEmpty()) {
            return Optional.empty();
        }
        String hash = currentHash(template.get(), locale).orElse(null);
        if (hash == null) {
            return Optional.empty();
        }
        return versionDao.findByTemplateIdAndLocaleAndTextHash(template.get().getId(), locale, hash)
                .filter(v -> v.getStatus() == WhatsAppTemplateStatus.APPROVED && v.getTwilioContentSid() != null)
                .map(v -> new ActiveVersion(v.getTwilioContentSid(), v.getVersion(), List.copyOf(v.getVariableNames())));
    }

    /**
     * Hash of the template's current WhatsApp text in {@code locale}; empty when the text cannot be
     * converted. A version whose {@code text_hash} differs from this value is {@code OUTDATED} (R18.5).
     */
    public Optional<String> currentHash(MessageTemplateEntity template, String locale) {
        try {
            return Optional.of(sha256(buildWhatsAppText(textOf(template, locale), locale).text()));
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }

    /** True when {@code version} no longer matches the template's current text (reported as OUTDATED). */
    public boolean isOutdated(MessageTemplateEntity template, MessageTemplateWhatsAppEntity version) {
        return currentHash(template, version.getLocale()).map(h -> !h.equals(version.getTextHash())).orElse(true);
    }

    /**
     * Builds the {@code ContentVariables} map for sending {@code version}: positional keys
     * {@code "1".."n"} from {@code params} (in {@code variableNames} order) and {@code "n+1"} from the
     * notification body and absolute link, falling back to the public base URL (R18.3).
     *
     * @param link absolute link or {@code null}
     */
    public Map<String, String> buildContentVariables(ActiveVersion version, Map<String, Object> params,
                                                     String body, String link) {
        Map<String, String> variables = new LinkedHashMap<>();
        List<String> names = version.variableNames();
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            String value;
            if (TAIL_VARIABLE.equals(name)) {
                value = tailValue(body, link);
            } else {
                Object raw = params == null ? null : params.get(name);
                value = raw == null ? "" : String.valueOf(raw);
            }
            variables.put(String.valueOf(i + 1), sanitizeVariable(value));
        }
        return variables;
    }

    private String tailValue(String body, String link) {
        StringBuilder sb = new StringBuilder();
        if (body != null && !body.isBlank()) {
            sb.append(body.trim());
        }
        if (link != null && !link.isBlank()) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(link.trim());
        }
        return sb.length() == 0 ? properties.publicBaseUrl() : sb.toString();
    }

    // ----------------------------------------------------------- text builder

    /**
     * Converts a template text into the WhatsApp body: named placeholders become positional variables
     * in order of first appearance, followed by a tail variable and a static closing line.
     *
     * @throws IllegalArgumentException when the text cannot satisfy the WhatsApp rules (adjacent
     *                                  variables, too many variables for the text length, body too long)
     */
    public static WhatsAppText buildWhatsAppText(String raw, String locale) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Template text is blank");
        }
        List<String> names = new ArrayList<>();
        Map<String, Integer> index = new HashMap<>();
        Matcher m = PLACEHOLDER.matcher(raw.trim());
        StringBuilder converted = new StringBuilder();
        while (m.find()) {
            String name = m.group(1);
            Integer position = index.get(name);
            if (position == null) {
                names.add(name);
                position = names.size();
                index.put(name, position);
            }
            m.appendReplacement(converted, Matcher.quoteReplacement("{{" + position + "}}"));
        }
        m.appendTail(converted);

        String head = converted.toString().trim();
        if (ADJACENT_VARIABLES.matcher(head).find()) {
            throw new IllegalArgumentException(
                    "WhatsApp does not allow two variables next to each other: separate the placeholders with text");
        }
        if (head.startsWith("{{")) {
            head = LEADING + head;
        }
        if (head.endsWith("}}")) {
            head = head + ".";
        }
        int tailIndex = names.size() + 1;
        if (tailIndex > MAX_VARIABLES) {
            throw new IllegalArgumentException("WhatsApp allows at most " + MAX_VARIABLES + " variables");
        }
        String closing = "pl".equalsIgnoreCase(locale) ? CLOSING_PL : CLOSING_RU;
        String text = head + "\n\n{{" + tailIndex + "}}\n\n" + closing;

        if (text.length() > MAX_BODY_LENGTH) {
            throw new IllegalArgumentException("WhatsApp template body exceeds " + MAX_BODY_LENGTH + " characters");
        }
        int words = countStaticWords(text);
        if (words < 2 * tailIndex + 1) {
            throw new IllegalArgumentException("WhatsApp needs at least " + (2 * tailIndex + 1)
                    + " non-variable words for " + tailIndex + " variables, the text has " + words);
        }
        List<String> variableNames = new ArrayList<>(names);
        variableNames.add(TAIL_VARIABLE);
        return new WhatsAppText(text, variableNames);
    }

    private static int countStaticWords(String text) {
        String withoutVariables = POSITIONAL.matcher(text).replaceAll(" ");
        int count = 0;
        for (String token : WHITESPACE.split(withoutVariables.trim())) {
            if (!token.isEmpty()) {
                count++;
            }
        }
        return count;
    }

    /**
     * Makes a value valid for an out-of-session WhatsApp variable: line breaks, tabs and repeated spaces
     * collapse to one space, the result is trimmed and capped at {@value #MAX_VARIABLE_LENGTH}
     * characters. A blank value becomes "-" because an empty variable is rejected.
     */
    public static String sanitizeVariable(String value) {
        String collapsed = value == null ? "" : WHITESPACE.matcher(value).replaceAll(" ").trim();
        if (collapsed.isEmpty()) {
            return "-";
        }
        return collapsed.length() > MAX_VARIABLE_LENGTH ? collapsed.substring(0, MAX_VARIABLE_LENGTH) : collapsed;
    }

    // ---------------------------------------------------------------- helpers

    /** Lower-case Twilio template name {@code foremen_<key>_<locale>_v<version>}, only {@code [a-z0-9_]}. */
    static String approvalName(String key, String locale, int version) {
        String safeKey = key.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
        return "foremen_" + safeKey + "_" + locale + "_v" + version;
    }

    private static Map<String, String> sampleVariables(List<String> variableNames) {
        Map<String, String> samples = new LinkedHashMap<>();
        for (int i = 0; i < variableNames.size(); i++) {
            String name = variableNames.get(i);
            samples.put(String.valueOf(i + 1), TAIL_VARIABLE.equals(name) ? "Details https://app.foremen.example/notifications" : name);
        }
        return samples;
    }

    private static String textOf(MessageTemplateEntity template, String locale) {
        return "pl".equalsIgnoreCase(locale) ? template.getTextPl() : template.getTextRu();
    }

    private static String truncate(String message) {
        if (message == null) {
            return null;
        }
        return message.length() > MAX_ERROR_LENGTH ? message.substring(0, MAX_ERROR_LENGTH) : message;
    }

    static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }

    private static final class Counters {
        int submitted;
        int refreshed;
        int failed;

        SyncResult result() {
            return new SyncResult(true, submitted, refreshed, failed);
        }
    }
}
