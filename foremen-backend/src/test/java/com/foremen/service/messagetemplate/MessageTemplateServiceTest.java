package com.foremen.service.messagetemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.foremen.dao.MessageTemplateDao;
import com.foremen.dao.model.MessageTemplateEntity;
import com.foremen.service.messagetemplate.MessageTemplateService.Violation;
import com.foremen.service.messagetemplate.MessageTemplateService.ViolationCode;

/**
 * FOR-05-07c task 6.4: unit tests of the placeholder parser, rendering, fallback, cache and validation of
 * {@link MessageTemplateService}.
 *
 * <p><b>Validates: Requirements 8.3, 8.4, 16.3, 16.4, 16.5, 17.3</b>
 */
class MessageTemplateServiceTest {

    private MessageTemplateDao dao;
    private MessageTemplateService service;

    @BeforeEach
    void setUp() {
        dao = mock(MessageTemplateDao.class);
        service = new MessageTemplateService(dao);
    }

    private static MessageTemplateEntity template(String key, String ru, String pl, String... allowed) {
        MessageTemplateEntity e = new MessageTemplateEntity();
        e.setKey(key);
        e.setTextRu(ru);
        e.setTextPl(pl);
        e.setAllowedParams(List.of(allowed));
        return e;
    }

    private void stub(MessageTemplateEntity e) {
        when(dao.findByKey(e.getKey())).thenReturn(Optional.of(e));
    }

    // ------------------------------------------------------------------ parser

    @Test
    @DisplayName("extractPlaceholders: order of first appearance, no duplicates, whitespace tolerated")
    void extractPlaceholders() {
        assertThat(MessageTemplateService.extractPlaceholders("{{b}} и {{ a }} и {{b}} и {{c_1}}"))
                .containsExactly("b", "a", "c_1");
        assertThat(MessageTemplateService.extractPlaceholders("без плейсхолдеров")).isEmpty();
        assertThat(MessageTemplateService.extractPlaceholders(null)).isEmpty();
        // names must start with a letter
        assertThat(MessageTemplateService.extractPlaceholders("{{1}} {{_x}}")).isEmpty();
    }

    @Test
    @DisplayName("hasBalancedBraces: detects unclosed, stray and nested braces")
    void balancedBraces() {
        assertThat(MessageTemplateService.hasBalancedBraces("ok {{a}} ok")).isTrue();
        assertThat(MessageTemplateService.hasBalancedBraces("single { brace } is fine")).isTrue();
        assertThat(MessageTemplateService.hasBalancedBraces(null)).isTrue();
        assertThat(MessageTemplateService.hasBalancedBraces("open {{a")).isFalse();
        assertThat(MessageTemplateService.hasBalancedBraces("close a}}")).isFalse();
        assertThat(MessageTemplateService.hasBalancedBraces("{{a {{b}} }}")).isFalse();
    }

    // ----------------------------------------------------------------- render

    @Test
    @DisplayName("render: substitutes in the recipient locale, PL for pl and RU for everything else")
    void renderPicksLocale() {
        stub(template("k", "Привет {{name}}", "Cześć {{name}}", "name"));
        Map<String, Object> params = Map.of("name", "Ala");

        assertThat(service.render("k", Locale.forLanguageTag("pl"), params)).isEqualTo("Cześć Ala");
        assertThat(service.render("k", Locale.forLanguageTag("ru"), params)).isEqualTo("Привет Ala");
        assertThat(service.render("k", Locale.ENGLISH, params)).isEqualTo("Привет Ala");
        assertThat(service.render("k", null, params)).isEqualTo("Привет Ala");
    }

    @Test
    @DisplayName("render: missing value gives an empty string, numbers are stringified, repeats are all replaced")
    void renderMissingAndNumbers() {
        stub(template("k", "№{{n}} {{n}} {{who}}!", "#{{n}} {{n}} {{who}}!", "n", "who"));
        Map<String, Object> params = new HashMap<>();
        params.put("n", 7);
        params.put("who", null);

        assertThat(service.render("k", Locale.ENGLISH, params)).isEqualTo("№7 7 !");
        assertThat(service.render("k", Locale.ENGLISH, null)).isEqualTo("№  !");
    }

    @Test
    @DisplayName("render: apostrophes, unicode and regex specials in values are kept literally")
    void renderLiteralValues() {
        stub(template("k", "Не {{v}} d'Artagnan", "Nie {{v}} ł'ą", "v"));

        assertThat(service.render("k", Locale.ENGLISH, Map.of("v", "$1 \\ \\0 ${x} ęśą 🙂")))
                .isEqualTo("Не $1 \\ \\0 ${x} ęśą 🙂 d'Artagnan");
        assertThat(service.render("k", Locale.forLanguageTag("pl"), Map.of("v", "x"))).isEqualTo("Nie x ł'ą");
    }

    @Test
    @DisplayName("render: unknown key throws, tryRender returns empty")
    void renderUnknownKey() {
        when(dao.findByKey(anyString())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.render("nope", Locale.ENGLISH, Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(service.tryRender("nope", Locale.ENGLISH, Map.of())).isEmpty();
        assertThat(service.get(null)).isEmpty();
        assertThat(service.get("  ")).isEmpty();
    }

    // -------------------------------------------------------------- renderSafe

    @Test
    @DisplayName("renderSafe: unknown type falls back to notification.generic in the recipient locale (R8.3)")
    void renderSafeFallsBackToGeneric() {
        stub(template(MessageTemplateService.GENERIC_KEY, "Новое уведомление RU", "Nowe powiadomienie PL"));
        when(dao.findByKey("notification.unknown")).thenReturn(Optional.empty());

        assertThat(service.renderSafe("notification.unknown", Locale.forLanguageTag("pl"), Map.of()))
                .isEqualTo("Nowe powiadomienie PL");
        assertThat(service.renderSafe("notification.unknown", Locale.forLanguageTag("ru"), Map.of()))
                .isEqualTo("Новое уведомление RU");
    }

    @Test
    @DisplayName("renderSafe: a blank render result falls back to generic")
    void renderSafeBlankResult() {
        stub(template("k", "{{a}}", "{{a}}", "a"));
        stub(template(MessageTemplateService.GENERIC_KEY, "G-ru", "G-pl"));

        assertThat(service.renderSafe("k", Locale.ENGLISH, Map.of())).isEqualTo("G-ru");
    }

    @Test
    @DisplayName("renderSafe: a DAO failure and a missing generic row still yield the hard-coded text")
    void renderSafeHardFallback() {
        when(dao.findByKey(anyString())).thenThrow(new IllegalStateException("db down"));

        assertThat(service.renderSafe("k", Locale.forLanguageTag("pl"), null)).isEqualTo("Nowe powiadomienie");
        assertThat(service.renderSafe("k", Locale.ENGLISH, null)).isEqualTo("Новое уведомление");
        assertThat(service.renderSafe(null, null, null)).isNotBlank();
    }

    // ------------------------------------------------------------------- cache

    @Test
    @DisplayName("get: cached after the first lookup; evict(key) and evictAll() force a reload (R16.4)")
    void cacheAndEviction() {
        MessageTemplateEntity e = template("k", "v1", "v1pl");
        stub(e);

        assertThat(service.render("k", Locale.ENGLISH, null)).isEqualTo("v1");
        assertThat(service.render("k", Locale.ENGLISH, null)).isEqualTo("v1");
        verify(dao, times(1)).findByKey("k");

        e.setTextRu("v2");
        assertThat(service.render("k", Locale.ENGLISH, null)).as("stale until evicted").isEqualTo("v1");

        service.evict("k");
        assertThat(service.render("k", Locale.ENGLISH, null)).isEqualTo("v2");
        verify(dao, times(2)).findByKey("k");

        e.setTextRu("v3");
        service.evictAll();
        assertThat(service.render("k", Locale.ENGLISH, null)).isEqualTo("v3");
        service.evict(null); // must not throw
    }

    @Test
    @DisplayName("get: a missing row is not cached, so a later insert is picked up")
    void missingRowNotCached() {
        when(dao.findByKey("k")).thenReturn(Optional.empty());
        assertThat(service.get("k")).isEmpty();

        stub(template("k", "now", "teraz"));
        assertThat(service.get("k")).isPresent();
    }

    // -------------------------------------------------------------- validation

    @Test
    @DisplayName("validate: a valid pair has no violations")
    void validateOk() {
        assertThat(service.validate("Смета {{project}}", "Wycena {{project}}", List.of("project"))).isEmpty();
        assertThat(service.validate("a", "b", null)).isEmpty();
    }

    @Test
    @DisplayName("validate: blank, too long, unbalanced and unknown placeholder are reported per locale")
    void validateViolations() {
        String tooLong = "x".repeat(MessageTemplateService.MAX_TEXT_LENGTH + 1);
        String exactly = "x".repeat(MessageTemplateService.MAX_TEXT_LENGTH);

        assertThat(service.validate(" ", null, List.of()))
                .containsExactly(new Violation("ru", ViolationCode.BLANK, null),
                        new Violation("pl", ViolationCode.BLANK, null));
        assertThat(service.validate(tooLong, exactly, List.of()))
                .containsExactly(new Violation("ru", ViolationCode.TOO_LONG, null));
        assertThat(service.validate("ok", "open {{a", List.of("a")))
                .containsExactly(new Violation("pl", ViolationCode.UNBALANCED, null));
        assertThat(service.validate("{{ghost}} {{a}}", "ok", List.of("a")))
                .containsExactly(new Violation("ru", ViolationCode.UNKNOWN_PLACEHOLDER, "ghost"));
    }
}
