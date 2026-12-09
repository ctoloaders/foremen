package com.foremen.service.messagetemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import com.foremen.dao.MessageTemplateDao;
import com.foremen.dao.model.MessageTemplateEntity;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Tag;

/**
 * FOR-05-07c task 6.4, property P5 <i>Render safety</i>: for any params map and any stored text,
 * {@link MessageTemplateService#renderSafe} never throws and never returns blank; and for any well-formed
 * template, with brace-free values, no {@code {{placeholder}}} is left unresolved.
 *
 * <p>The second property is restricted to well-formed texts and brace-free values on purpose: substitution
 * is single-pass, so a value that itself contains a placeholder is emitted literally.
 *
 * <p><b>Validates: Requirements 8.3, 8.4, 16.3</b>
 */
@Tag("Feature: FOR-05-07c, Property 5: Render safety")
class MessageTemplateRenderSafetyPropertyTest {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([A-Za-z][A-Za-z0-9_]*)\\s*\\}\\}");
    private static final List<String> NAMES = List.of("project", "seqNo", "date", "name", "amount");

    private static MessageTemplateService serviceWith(String textRu, String textPl) {
        MessageTemplateDao dao = mock(MessageTemplateDao.class);
        MessageTemplateEntity e = new MessageTemplateEntity();
        e.setKey("k");
        e.setTextRu(textRu);
        e.setTextPl(textPl);
        e.setAllowedParams(NAMES);
        when(dao.findByKey("k")).thenReturn(Optional.of(e));
        when(dao.findByKey(MessageTemplateService.GENERIC_KEY)).thenReturn(Optional.empty());
        return new MessageTemplateService(dao);
    }

    @Provide
    Arbitrary<String> anyStoredText() {
        Arbitrary<String> chunk = Arbitraries.oneOf(
                Arbitraries.strings().withCharRange('a', 'z').ofMaxLength(8),
                Arbitraries.strings().withCharRange('а', 'я').ofMaxLength(8),
                Arbitraries.of("{{", "}}", "{", "}", "$", "\\", "'", " ", "\n", "{{name}}", "{{ ghost }}", "{{1}}", "%s"));
        return chunk.list().ofMaxSize(12).map(l -> String.join("", l));
    }

    @Provide
    Arbitrary<Map<String, Object>> anyParams() {
        Arbitrary<Object> value = Arbitraries.oneOf(
                Arbitraries.strings().ofMaxLength(20).map(s -> (Object) s),
                Arbitraries.integers().map(i -> (Object) i),
                Arbitraries.of("{{name}}", "$1", "\\", "}}", "").map(s -> (Object) s),
                Arbitraries.just((Object) null));
        return Arbitraries.maps(Arbitraries.of(NAMES), value).ofMaxSize(5)
                .map(m -> new HashMap<String, Object>(m))
                .injectNull(0.1)
                .map(m -> (Map<String, Object>) m);
    }

    @Provide
    Arbitrary<Locale> anyLocale() {
        return Arbitraries.of(Locale.forLanguageTag("ru"), Locale.forLanguageTag("pl"), Locale.ENGLISH, null);
    }

    @Property(tries = 300)
    void renderSafeNeverThrowsAndNeverReturnsBlank(
            @ForAll("anyStoredText") String ru,
            @ForAll("anyStoredText") String pl,
            @ForAll("anyParams") Map<String, Object> params,
            @ForAll("anyLocale") Locale locale) {
        MessageTemplateService service = serviceWith(ru, pl);

        assertThatCode(() -> service.renderSafe("k", locale, params)).doesNotThrowAnyException();
        assertThat(service.renderSafe("k", locale, params)).isNotBlank();
        assertThat(service.renderSafe("missing.key", locale, params)).isNotBlank();
    }

    @Provide
    Arbitrary<String> wellFormedText() {
        Arbitrary<String> literal = Arbitraries.strings().withCharRange('a', 'z').withCharRange('а', 'я')
                .withChars(' ', '.', ',', '\'', '$', '\\').ofMinLength(1).ofMaxLength(10);
        Arbitrary<String> placeholder = Arbitraries.of(NAMES)
                .flatMap(n -> Arbitraries.of("{{" + n + "}}", "{{ " + n + " }}"));
        return Arbitraries.oneOf(literal, placeholder).list().ofMinSize(1).ofMaxSize(10)
                .map(l -> String.join("", l));
    }

    @Provide
    Arbitrary<Map<String, Object>> braceFreeParams() {
        Arbitrary<Object> value = Arbitraries.oneOf(
                Arbitraries.strings().withCharRange('a', 'z').withChars('$', '\\', ' ').ofMaxLength(12)
                        .map(s -> (Object) s),
                Arbitraries.integers().map(i -> (Object) i),
                Arbitraries.just((Object) null));
        return Arbitraries.maps(Arbitraries.of(NAMES), value).ofMaxSize(5)
                .map(m -> (Map<String, Object>) new HashMap<String, Object>(m));
    }

    @Property(tries = 300)
    void wellFormedTemplateLeavesNoUnresolvedPlaceholder(
            @ForAll("wellFormedText") String ru,
            @ForAll("wellFormedText") String pl,
            @ForAll("braceFreeParams") Map<String, Object> params,
            @ForAll("anyLocale") Locale locale) {
        MessageTemplateService service = serviceWith(ru, pl);

        String out = service.renderSafe("k", locale, params);

        assertThat(PLACEHOLDER.matcher(out).find()).as("unresolved placeholder in <%s>", out).isFalse();
        assertThat(out).doesNotContain("{{");
    }
}
