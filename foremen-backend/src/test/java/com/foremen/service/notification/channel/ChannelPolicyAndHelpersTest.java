package com.foremen.service.notification.channel;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.foremen.dao.model.NotificationChannel;

/**
 * FOR-05-07c task 6.2: pure logic of the preference side (SMS role gate, defaults, phone normalization,
 * masking), P4 token safety of the generators, and the ABAC seed of {@code 404}.
 *
 * <p><b>Validates: Requirements 3, 4, 5.2, 13.2, 13.3, 15.1, 15.2</b>
 */
class ChannelPolicyAndHelpersTest {

    private final ChannelPolicy policy = new ChannelPolicy();

    @Test
    @DisplayName("SMS is allowed only for CLIENT and MANAGER; the other channels for every role")
    void smsRoleGate() {
        for (String role : new String[] {"CLIENT", "MANAGER"}) {
            assertThat(policy.isAllowedForRole(NotificationChannel.SMS, role)).as(role).isTrue();
        }
        for (String role : new String[] {"ADMIN", "ESTIMATOR", "FOREMAN", "WORKER", "FINANCIER", "SALESMAN", "BUYER", null}) {
            assertThat(policy.isAllowedForRole(NotificationChannel.SMS, role)).as(String.valueOf(role)).isFalse();
            for (NotificationChannel c : new NotificationChannel[] {
                    NotificationChannel.EMAIL, NotificationChannel.TELEGRAM, NotificationChannel.WHATSAPP}) {
                assertThat(policy.isAllowedForRole(c, role)).as(role + "/" + c).isTrue();
            }
        }
    }

    @Test
    @DisplayName("defaults: only EMAIL is on")
    void defaults() {
        assertThat(ChannelPreferenceService.defaultEnabled(NotificationChannel.EMAIL)).isTrue();
        assertThat(ChannelPreferenceService.defaultEnabled(NotificationChannel.TELEGRAM)).isFalse();
        assertThat(ChannelPreferenceService.defaultEnabled(NotificationChannel.WHATSAPP)).isFalse();
        assertThat(ChannelPreferenceService.defaultEnabled(NotificationChannel.SMS)).isFalse();
    }

    @Test
    @DisplayName("phone normalization to E.164 and rejection of garbage")
    void phoneNormalization() {
        assertThat(ChannelPreferenceService.normalizePhone("+48 123-456-789")).isEqualTo("+48123456789");
        assertThat(ChannelPreferenceService.normalizePhone("0048 (123) 456 789")).isEqualTo("+48123456789");
        assertThat(ChannelPreferenceService.normalizePhone("123456789")).isEqualTo("+48123456789");
        assertThat(ChannelPreferenceService.normalizePhone("+7 999 123 45 67")).isEqualTo("+79991234567");
        assertThat(ChannelPreferenceService.normalizePhone(null)).isNull();
        assertThat(ChannelPreferenceService.normalizePhone("  ")).isNull();
        assertThat(ChannelPreferenceService.normalizePhone("abc")).isNull();
        assertThat(ChannelPreferenceService.normalizePhone("+0123456789")).isNull();
        assertThat(ChannelPreferenceService.normalizePhone("12345")).isNull();
    }

    @Test
    @DisplayName("masking never shows a full phone or e-mail")
    void masking() {
        assertThat(ChannelPreferenceService.maskPhone("+48123456789")).isEqualTo("+48 ••• ••• 789");
        assertThat(ChannelPreferenceService.maskPhone(null)).isNull();
        assertThat(ChannelPreferenceService.maskEmail("anna@example.com")).isEqualTo("a***@example.com");
        assertThat(ChannelPreferenceService.maskEmail("")).isNull();
        assertThat(ChannelPreferenceService.maskEmail("no-at-sign")).isEqualTo("***");
    }

    @Test
    @DisplayName("P4: Telegram tokens are url-safe, >= 256 bit and match the bot's link_ pattern; hashes are 64 hex")
    void telegramTokenSafety() {
        for (int i = 0; i < 200; i++) {
        String token = ChannelLinkService.newTelegramToken();
        assertThat(token).matches("[A-Za-z0-9_-]{43}");
        assertThat("link_" + token).matches("^link_[A-Za-z0-9_-]{20,64}$");
        String hash = ChannelLinkService.sha256Hex(token);
        assertThat(hash).matches("[0-9a-f]{64}").isNotEqualTo(token);
        assertThat(ChannelLinkService.sha256Hex(token)).isEqualTo(hash);
        }
    }

    @Test
    @DisplayName("P4: WhatsApp codes use the unambiguous alphabet, are 8 long and do not repeat")
    void whatsappCodeSafety() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 2000; i++) {
            String code = ChannelLinkService.newWhatsAppCode();
            assertThat(code).hasSize(ChannelLinkService.CODE_LENGTH);
            code.chars().forEach(ch -> assertThat(ChannelLinkService.CODE_ALPHABET).contains(String.valueOf((char) ch)));
            seen.add(code);
        }
        assertThat(seen.size()).as("no collisions in 2000 draws of 31^8").isEqualTo(2000);
        assertThat(ChannelLinkService.CODE_ALPHABET).doesNotContain("0", "O", "1", "I", "L");
        assertThat(ChannelLinkService.TOKEN_TTL_MINUTES).isEqualTo(15);
        assertThat(ChannelLinkService.MAX_TOKENS_PER_HOUR).isEqualTo(10);
    }

    @Test
    @DisplayName("sensitive values never reach toString of the address and credential records")
    void secretsNotInToString() {
        assertThat(new ChannelAddress("123456789").toString()).doesNotContain("123456789");
        var tg = new NotificationChannelsProperties.Telegram("bot-secret", "foremen_bot", "hook-secret",
                "https://hook.example.test/api/public/telegram/webhook");
        assertThat(tg.toString()).doesNotContain("bot-secret").doesNotContain("hook-secret");
        var tw = new NotificationChannelsProperties.Twilio("ACsid", "auth-secret", "", "", "", "", "", "", null);
        assertThat(tw.toString()).doesNotContain("ACsid").doesNotContain("auth-secret");
    }

    // ------------------------------------------------------------------ ABAC seed (Req 15.1, 15.2)

    private static final Path CHANGESETS = Path.of("database_files/changesets");
    private static final Pattern ROLE_INSERT = Pattern.compile(
            "<insert\\s+tableName=\"roles\"\\s*>(.*?)</insert>", Pattern.DOTALL);
    private static final Pattern CODE = Pattern.compile("name=\"code\"\\s+value=\"([^\"]+)\"");
    private static final Pattern ROLE_IN = Pattern.compile("r\\.code\\s+IN\\s*\\(([^)]*)\\)");

    @Test
    @DisplayName("404 grants NOTIFICATION_CHANNELS CRUD to every seeded role and the log / templates to ADMIN only")
    void seedCoversEveryRole() throws IOException {
        Set<String> allRoles = new TreeSet<>();
        try (Stream<Path> files = Files.list(CHANGESETS)) {
            for (Path p : (Iterable<Path>) files.filter(f -> f.toString().endsWith(".xml"))::iterator) {
                Matcher inserts = ROLE_INSERT.matcher(Files.readString(p, StandardCharsets.UTF_8));
                while (inserts.find()) {
                    Matcher code = CODE.matcher(inserts.group(1));
                    if (code.find()) {
                        allRoles.add(code.group(1));
                    }
                }
            }
        }
        assertThat(allRoles).contains("ADMIN", "MANAGER", "ESTIMATOR", "CLIENT");

        String seed = Files.readString(CHANGESETS.resolve("404-seed-notification-channel-resources.xml"),
                StandardCharsets.UTF_8);
        Set<String> granted = new TreeSet<>();
        Matcher lists = ROLE_IN.matcher(seed);
        while (lists.find()) {
            for (String part : lists.group(1).split(",")) {
                granted.add(part.trim().replace("'", ""));
            }
        }
        assertThat(granted).as("roles granted NOTIFICATION_CHANNELS").containsAll(allRoles);

        // the log and the templates are guarded for exact ADMIN only
        assertThat(seed).contains("WHERE r.code = 'ADMIN'")
                .contains("res.code = 'NOTIFICATION_DELIVERY_LOG'")
                .contains("res.code = 'MESSAGE_TEMPLATES'");
        assertThat(seed).contains("o.code = 'READ'").contains("o.code IN ('READ', 'UPDATE')");
    }
}
