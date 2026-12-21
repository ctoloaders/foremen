package com.foremen.service.messagetemplate;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * FOR-05-07c task 6.4 (R16.2, R8.3): every notification type emitted by backend code has a non-blank RU and
 * PL template in the seed changesets {@code 407-seed-message-templates.xml} and {@code 409-seed-team-message-templates.xml}. A type without a template is
 * rendered as the generic fallback text, so a gap would silently degrade the notification text.
 *
 * <p>The emitted types are found by scanning {@code src/main/java} for constants of the form
 * {@code static final String X = "notification.…"} (the {@code TYPE_*} constants of the emitters and the
 * equivalent {@code NOTIFICATION_*} constants of the team notifications).
 *
 * <h2>Deliberate exclusions</h2>
 * <ul>
 *   <li>{@link #NOT_NOTIFICATION_TYPES}: {@code notification.whatsapp.*} are message-bundle keys of the
 *       TwiML replies of the WhatsApp webhook ({@code messages*.properties}), not notification types.</li>
 *   <li>{@link #KNOWN_GAPS}: emitted types that are <b>known to have no seeded template</b>. They were never
 *       part of the frontend {@code notification} locale block the seed was generated from, so today they
 *       render as {@code notification.generic}. The test reports them explicitly: it fails when a type is
 *       missing and not listed, and also fails when a listed type has been seeded (remove it from the list
 *       then), so the list cannot go stale.</li>
 * </ul>
 *
 * <p><b>Validates: Requirements 16.2, 8.3, 8.9</b>
 */
class MessageTemplateSeedCompletenessTest {

    private static final Path BACKEND = Path.of(System.getProperty("user.dir"));
    private static final Path MAIN_JAVA = BACKEND.resolve("src/main/java");
    private static final List<Path> SEEDS = List.of(
            BACKEND.resolve("database_files/changesets/407-seed-message-templates.xml"),
            BACKEND.resolve("database_files/changesets/409-seed-team-message-templates.xml"),
            BACKEND.resolve("database_files/changesets/427-seed-client-material-notification-templates.xml"),
            BACKEND.resolve("database_files/changesets/429-seed-package-funded-message-template.xml"));

    private static final Pattern EMITTED = Pattern.compile(
            "static final String\\s+[A-Z0-9_]+\\s*=\\s*\"(notification\\.[A-Za-z0-9_.]+)\"");
    private static final Pattern SEED_ROW = Pattern.compile(
            "SELECT '((?:[^']|'')*)',\\s*'((?:[^']|'')*)',\\s*'((?:[^']|'')*)',\\s*'(\\[[^']*\\])'::jsonb");

    /** Message-bundle keys of the WhatsApp webhook replies: not notification types, no template needed. */
    static final Set<String> NOT_NOTIFICATION_TYPES = Set.of(
            "notification.whatsapp.linked",
            "notification.whatsapp.invalidCode",
            "notification.whatsapp.help",
            "notification.telegram.error",
            "notification.telegram.help",
            "notification.telegram.invalid",
            "notification.telegram.linked");

    /**
     * KNOWN GAP: emitted by {@code ProjectMemberService} ({@code NOTIFICATION_*} constants, task team
     * notifications) but absent from the locale JSON the seed was generated from, hence absent from the seed.
     * {@code notification.team.workerTypeChanged} was the originally reported gap; the other three
     * {@code notification.team.*} types have the same cause. Until templates are seeded these render as
     * {@code notification.generic}.
     */
    static final Set<String> KNOWN_GAPS = Set.of();

    record SeedRow(String key, String textRu, String textPl, String allowedParams) { }

    private static Map<String, List<String>> emittedTypes() throws IOException {
        Map<String, List<String>> types = new TreeMap<>();
        try (Stream<Path> files = Files.walk(MAIN_JAVA)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                Matcher m = EMITTED.matcher(Files.readString(file, StandardCharsets.UTF_8));
                while (m.find()) {
                    types.computeIfAbsent(m.group(1), k -> new ArrayList<>()).add(file.getFileName().toString());
                }
            }
        }
        return types;
    }

    private static Map<String, SeedRow> seed() throws IOException {
        Map<String, SeedRow> rows = new LinkedHashMap<>();
        for (Path seedFile : SEEDS) {
            Matcher m = SEED_ROW.matcher(Files.readString(seedFile, StandardCharsets.UTF_8));
            while (m.find()) {
                rows.put(unescape(m.group(1)), new SeedRow(unescape(m.group(1)), unescape(m.group(2)),
                        unescape(m.group(3)), m.group(4)));
            }
        }
        return rows;
    }

    private static String unescape(String sql) {
        return sql.replace("''", "'");
    }

    @Test
    @DisplayName("the scan finds the emitted types and the seed rows (guards the test itself)")
    void scanFindsData() throws IOException {
        assertThat(emittedTypes()).hasSizeGreaterThan(50);
        assertThat(seed()).hasSizeGreaterThan(50)
                .containsKeys(MessageTemplateService.GENERIC_KEY, MessageTemplateService.EMAIL_SUBJECT_PREFIX_KEY);
    }

    @Test
    @DisplayName("every emitted notification type has a non-blank RU and PL template, except the documented known gaps")
    void everyEmittedTypeIsSeeded() throws IOException {
        Map<String, SeedRow> seed = seed();
        Set<String> missing = new TreeSet<>();
        for (String type : emittedTypes().keySet()) {
            if (NOT_NOTIFICATION_TYPES.contains(type)) {
                continue;
            }
            SeedRow row = seed.get(type);
            if (row == null || row.textRu().isBlank() || row.textPl().isBlank()) {
                missing.add(type);
            }
        }

        Set<String> unexpected = new TreeSet<>(missing);
        unexpected.removeAll(KNOWN_GAPS);
        assertThat(unexpected)
                .as("emitted notification types without a seeded RU+PL template (add them to the seed, or to "
                        + "KNOWN_GAPS with a justification)")
                .isEmpty();
    }

    @Test
    @DisplayName("KNOWN_GAPS is exact: each listed type is still emitted and still unseeded")
    void knownGapsAreNotStale() throws IOException {
        Map<String, SeedRow> seed = seed();
        Set<String> emitted = emittedTypes().keySet();

        for (String gap : KNOWN_GAPS) {
            assertThat(emitted).as("known gap %s is no longer emitted: remove it from KNOWN_GAPS", gap).contains(gap);
            assertThat(seed).as("known gap %s is now seeded: remove it from KNOWN_GAPS", gap).doesNotContainKey(gap);
        }
    }

    @Test
    @DisplayName("seeded templates are valid: both texts non-blank and within limits, balanced, same placeholders, allowed_params cover them")
    void seededTemplatesAreValid() throws IOException {
        List<String> problems = new ArrayList<>();
        for (SeedRow row : seed().values()) {
            for (String[] text : new String[][] {{"ru", row.textRu()}, {"pl", row.textPl()}}) {
                if (text[1].isBlank()) {
                    problems.add(row.key() + "/" + text[0] + ": blank");
                }
                if (text[1].length() > MessageTemplateService.MAX_TEXT_LENGTH) {
                    problems.add(row.key() + "/" + text[0] + ": too long");
                }
                if (!MessageTemplateService.hasBalancedBraces(text[1])) {
                    problems.add(row.key() + "/" + text[0] + ": unbalanced braces");
                }
                for (String name : MessageTemplateService.extractPlaceholders(text[1])) {
                    if (!row.allowedParams().contains("\"" + name + "\"")) {
                        problems.add(row.key() + "/" + text[0] + ": placeholder " + name + " not in allowed_params");
                    }
                }
            }
            if (!Set.copyOf(MessageTemplateService.extractPlaceholders(row.textRu()))
                    .equals(Set.copyOf(MessageTemplateService.extractPlaceholders(row.textPl())))) {
                problems.add(row.key() + ": RU and PL use different placeholders");
            }
        }
        assertThat(problems).isEmpty();
    }
}
