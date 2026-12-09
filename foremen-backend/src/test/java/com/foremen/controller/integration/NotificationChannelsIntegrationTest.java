package com.foremen.controller.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.foremen.dao.NotificationLinkTokenDao;
import com.foremen.dao.RoleDao;
import com.foremen.dao.UserNotificationChannelDao;
import com.foremen.dao.model.NotificationChannel;
import com.foremen.dao.model.NotificationLinkTokenEntity;
import com.foremen.dao.model.RoleEntity;
import com.foremen.dao.model.UserEntity;
import com.foremen.dao.model.UserNotificationChannelEntity;
import com.foremen.service.notification.channel.SendResult;
import com.foremen.service.notification.channel.TelegramBotClient;
import com.foremen.testsupport.MockMvcSecurityConfig;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * FOR-05-07c task 6.2: preference endpoints, link-token issue / consume (Telegram bot webhook,
 * Twilio WhatsApp webhook) over the real filter chain (Testcontainers PostgreSQL).
 *
 * <p>The acting user id is the principal name ({@code user("<id>")}) with the {@code ADMIN} authority: the
 * {@code integration-test} profile seeds no ABAC matrix, so only the ADMIN bypass reaches the handlers; the
 * user's functional role (SMS gate) is the role stored on the user row.
 *
 * <p>Repeatability: unique per-run e-mails / chat ids / numbers; {@code @Transactional} rolls everything back.
 *
 * <p><b>Validates: Requirements 2, 3, 4, 5, 6, 13, 15</b>
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(MockMvcSecurityConfig.class)
@Testcontainers
@ActiveProfiles("integration-test")
@Transactional
class NotificationChannelsIntegrationTest {

    private static final String TELEGRAM_SECRET = "it-telegram-webhook-secret-0123";
    private static final String TWILIO_TOKEN = "it-twilio-auth-token";
    private static final String WEBHOOK_URL = "https://api.example.test/api/public/twilio/whatsapp";
    private static final AtomicLong RUN = new AtomicLong(System.currentTimeMillis() % 1_000_000_000L);

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("foremen_test")
            .withUsername("test")
            .withPassword("test");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "create-drop");
        registry.add("foremen.notifications.telegram.bot-token", () -> "it-bot-token");
        registry.add("foremen.notifications.telegram.bot-username", () -> "foremen_it_bot");
        registry.add("foremen.notifications.telegram.webhook-secret", () -> TELEGRAM_SECRET);
        registry.add("foremen.notifications.twilio.account-sid", () -> "ACit000000000000000000000000000000");
        registry.add("foremen.notifications.twilio.auth-token", () -> TWILIO_TOKEN);
        registry.add("foremen.notifications.twilio.sms-from", () -> "+48500000000");
        registry.add("foremen.notifications.twilio.whatsapp-from", () -> "+48500000001");
        registry.add("foremen.notifications.twilio.webhook-url", () -> WEBHOOK_URL);
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private RoleDao roleDao;
    @Autowired
    private UserNotificationChannelDao channelDao;
    @Autowired
    private NotificationLinkTokenDao tokenDao;
    @PersistenceContext
    private EntityManager entityManager;
    @MockitoBean
    private TelegramBotClient telegramBotClient;

    @BeforeEach
    void stubTelegramBot() {
        when(telegramBotClient.sendMessage(anyString(), anyString())).thenReturn(SendResult.ok());
    }

    // ------------------------------------------------------------------ fixtures

    private RoleEntity role(String code) {
        return roleDao.findByCode(code).orElseGet(() -> {
            RoleEntity r = new RoleEntity();
            r.setCode(code);
            r.setNameRU(code);
            r.setNamePL(code);
            entityManager.persist(r);
            entityManager.flush();
            return r;
        });
    }

    private UserEntity newUser(String roleCode, String phone) {
        long n = RUN.incrementAndGet();
        UserEntity u = new UserEntity();
        u.setName("User " + n);
        u.setEmail("nc" + n + "@example.com");
        u.setPhone(phone);
        u.setRole(role(roleCode));
        u.setLocale(Locale.forLanguageTag("pl"));
        entityManager.persist(u);
        entityManager.flush();
        return u;
    }

    private static RequestPostProcessor as(UserEntity u) {
        return user(String.valueOf(u.getId())).roles("ADMIN");
    }

    private static String chatId() {
        return String.valueOf(900_000_000L + RUN.incrementAndGet());
    }

    private static String number() {
        return "+4860" + String.format("%07d", RUN.incrementAndGet() % 10_000_000);
    }

    private String telegramToken(UserEntity u) throws Exception {
        String body = mockMvc.perform(post("/api/notification-channels/TELEGRAM/link-token").with(as(u)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deepLink").value(containsString("https://t.me/foremen_it_bot?start=link_")))
                .andReturn().getResponse().getContentAsString();
        Matcher m = Pattern.compile("start=link_([A-Za-z0-9_-]+)").matcher(body);
        assertThat(m.find()).isTrue();
        return m.group(1);
    }

    private String whatsappCode(UserEntity u) throws Exception {
        String body = mockMvc.perform(post("/api/notification-channels/WHATSAPP/link-token").with(as(u)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.whatsappNumber").value("+48500000001"))
                .andReturn().getResponse().getContentAsString();
        Matcher m = Pattern.compile("\"code\":\"([A-Z0-9]+)\"").matcher(body);
        assertThat(m.find()).isTrue();
        return m.group(1);
    }

    private static String telegramUpdate(String chatId, String text) {
        return "{\"update_id\":1,\"message\":{\"message_id\":7,\"chat\":{\"id\":" + chatId
                + ",\"type\":\"private\"},\"text\":\"" + text + "\"}}";
    }

    /** Posts a bot update with the webhook secret and returns the text the bot replied with. */
    private String sendStart(String token, String chat) throws Exception {
        mockMvc.perform(post("/api/public/telegram/webhook")
                        .header("X-Telegram-Bot-Api-Secret-Token", TELEGRAM_SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(telegramUpdate(chat, "/start link_" + token)))
                .andExpect(status().isOk());
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(telegramBotClient, atLeastOnce()).sendMessage(eq(chat), text.capture());
        return text.getValue();
    }

    private static String signature(String url, Map<String, String> params) throws Exception {
        StringBuilder sb = new StringBuilder(url);
        new TreeMap<>(params).forEach((k, v) -> sb.append(k).append(v));
        Mac mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec(TWILIO_TOKEN.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
        return Base64.getEncoder().encodeToString(mac.doFinal(sb.toString().getBytes(StandardCharsets.UTF_8)));
    }

    private org.springframework.test.web.servlet.ResultActions webhook(String body, String from, String signature)
            throws Exception {
        var req = post("/api/public/twilio/whatsapp")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("Body", body).param("From", from);
        if (signature != null) {
            req = req.header("X-Twilio-Signature", signature);
        }
        return mockMvc.perform(req);
    }

    private org.springframework.test.web.servlet.ResultActions signedWebhook(String body, String from)
            throws Exception {
        return webhook(body, from, signature(WEBHOOK_URL, Map.of("Body", body, "From", from)));
    }

    // ------------------------------------------------------------------ preferences (Req 2, 3, 4)

    @Test
    @DisplayName("GET: a user without rows sees defaults (EMAIL on, rest off), masked e-mail, no SMS for a non-SMS role")
    void listDefaults() throws Exception {
        UserEntity u = newUser("WORKER", "+48123456789");
        mockMvc.perform(get("/api/notification-channels").with(as(u)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].channel").value("EMAIL"))
                .andExpect(jsonPath("$[0].enabled").value(true))
                .andExpect(jsonPath("$[0].maskedAddress").value("n***@example.com"))
                .andExpect(jsonPath("$[1].channel").value("TELEGRAM"))
                .andExpect(jsonPath("$[1].enabled").value(false))
                .andExpect(jsonPath("$[1].linked").value(false))
                .andExpect(jsonPath("$[1].available").value(true))
                .andExpect(jsonPath("$[1].linkable").value(true))
                .andExpect(jsonPath("$[2].channel").value("WHATSAPP"))
                .andExpect(jsonPath("$[2].enabled").value(false));
        assertThat(channelDao.findByUserId(u.getId())).as("no row is created by a read").isEmpty();
    }

    @Test
    @DisplayName("GET: SMS is listed for CLIENT and MANAGER with a masked phone")
    void listIncludesSmsForAllowedRoles() throws Exception {
        for (String roleCode : List.of("CLIENT", "MANAGER")) {
            UserEntity u = newUser(roleCode, "+48 123 456 789");
            mockMvc.perform(get("/api/notification-channels").with(as(u)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$", hasSize(4)))
                    .andExpect(jsonPath("$[3].channel").value("SMS"))
                    .andExpect(jsonPath("$[3].linked").value(true))
                    .andExpect(jsonPath("$[3].maskedAddress").value("+48 ••• ••• 789"));
        }
    }

    @Test
    @DisplayName("PUT EMAIL off then on creates the row lazily; IN_APP and unknown channels are 400")
    void toggleEmailAndInvalidChannels() throws Exception {
        UserEntity u = newUser("WORKER", null);
        mockMvc.perform(put("/api/notification-channels/EMAIL").with(as(u))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false));
        assertThat(channelDao.findByUserIdAndChannel(u.getId(), NotificationChannel.EMAIL))
                .get().extracting(UserNotificationChannelEntity::isEnabled).isEqualTo(false);
        mockMvc.perform(put("/api/notification-channels/email").with(as(u))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true));

        mockMvc.perform(put("/api/notification-channels/IN_APP").with(as(u))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("error.notificationChannel.inAppLocked")));
        mockMvc.perform(put("/api/notification-channels/PIGEON").with(as(u))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("error.notificationChannel.unknownChannel")));
        mockMvc.perform(put("/api/notification-channels/EMAIL").with(as(u))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("PUT TELEGRAM / WHATSAPP on without a link is 409 notLinked")
    void enableWithoutLinkIs409() throws Exception {
        UserEntity u = newUser("WORKER", null);
        for (String channel : List.of("TELEGRAM", "WHATSAPP")) {
            mockMvc.perform(put("/api/notification-channels/" + channel).with(as(u))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code", is("error.notificationChannel.notLinked")));
        }
        // switching a channel off never needs a link
        mockMvc.perform(put("/api/notification-channels/TELEGRAM").with(as(u))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("SMS: forbidden for a non-allowed role (403), 422 phoneRequired without a valid phone, on with a phone")
    void smsGateAndPhone() throws Exception {
        UserEntity worker = newUser("WORKER", "+48123456789");
        mockMvc.perform(put("/api/notification-channels/SMS").with(as(worker))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code", is("error.notificationChannel.smsRoleForbidden")));
        assertThat(channelDao.findByUserIdAndChannel(worker.getId(), NotificationChannel.SMS)).isEmpty();

        UserEntity noPhone = newUser("CLIENT", "not a phone");
        mockMvc.perform(put("/api/notification-channels/SMS").with(as(noPhone))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code", is("error.notificationChannel.phoneRequired")));

        UserEntity manager = newUser("MANAGER", "500 600 700");
        mockMvc.perform(put("/api/notification-channels/SMS").with(as(manager))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.maskedAddress").value("+48 ••• ••• 700"));
    }

    @Test
    @DisplayName("ownership: the acting user's id comes from the token; another user's rows are untouched")
    void ownership() throws Exception {
        UserEntity a = newUser("WORKER", null);
        UserEntity b = newUser("WORKER", null);
        mockMvc.perform(put("/api/notification-channels/EMAIL").with(as(a))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
                .andExpect(status().isOk());
        assertThat(channelDao.findByUserId(a.getId())).hasSize(1);
        assertThat(channelDao.findByUserId(b.getId())).isEmpty();
        mockMvc.perform(get("/api/notification-channels").with(as(b)))
                .andExpect(jsonPath("$[0].enabled").value(true));
        // a user id in the path or body is not part of the contract
        mockMvc.perform(put("/api/notification-channels/EMAIL").with(as(b))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":false,\"userId\":" + a.getId() + "}"))
                .andExpect(status().isOk());
        assertThat(channelDao.findByUserIdAndChannel(a.getId(), NotificationChannel.EMAIL))
                .get().extracting(UserNotificationChannelEntity::isEnabled).isEqualTo(false);
        assertThat(channelDao.findByUserId(b.getId())).hasSize(1);
    }

    @Test
    @DisplayName("an anonymous request is 401")
    void anonymousIs401() throws Exception {
        mockMvc.perform(get("/api/notification-channels")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/notification-channels/TELEGRAM/link-token")).andExpect(status().isUnauthorized());
    }

    // ------------------------------------------------------------------ Telegram link (Req 5)

    @Test
    @DisplayName("Telegram: issue stores only a hash, bot handshake links, enables, hides the chat id; token is single-use")
    void telegramHappyPath() throws Exception {
        UserEntity u = newUser("FOREMAN", null);
        String token = telegramToken(u);
        assertThat(token).hasSize(43);
        List<NotificationLinkTokenEntity> rows = tokenDao.findByUserIdAndChannelAndUsedAtIsNull(u.getId(),
                NotificationChannel.TELEGRAM);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).getTokenHash()).hasSize(64).isNotEqualTo(token).doesNotContain(token);
        assertThat(rows.get(0).getExpiresAt()).isBetween(LocalDateTime.now().plusMinutes(14),
                LocalDateTime.now().plusMinutes(16));

        String chat = chatId();
        assertThat(sendStart(token, chat)).contains("został połączony");

        mockMvc.perform(get("/api/notification-channels").with(as(u)))
                .andExpect(jsonPath("$[1].channel").value("TELEGRAM"))
                .andExpect(jsonPath("$[1].linked").value(true))
                .andExpect(jsonPath("$[1].enabled").value(true))
                .andExpect(jsonPath("$[1].maskedAddress").doesNotExist())
                .andExpect(content().string(not(containsString(chat))));

        assertThat(sendStart(token, chatId())).contains("Link jest nieprawidłowy").contains("Ссылка недействительна");
    }

    @Test
    @DisplayName("Telegram webhook: missing / wrong secret is 401, nothing is linked; the old internal endpoint is gone")
    void telegramWebhookAuthAndRemovedInternalEndpoint() throws Exception {
        UserEntity u = newUser("FOREMAN", null);
        String token = telegramToken(u);
        String body = telegramUpdate(chatId(), "/start link_" + token);
        mockMvc.perform(post("/api/public/telegram/webhook").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/public/telegram/webhook").header("X-Telegram-Bot-Api-Secret-Token", "wrong")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        assertThat(tokenDao.findByUserIdAndChannelAndUsedAtIsNull(u.getId(), NotificationChannel.TELEGRAM))
                .as("token unused after rejected requests").hasSize(1);

        int internal = mockMvc.perform(post("/api/internal/notification-channels/telegram/link")
                        .header("X-Internal-Secret", "any")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + token + "\",\"chatId\":" + chatId() + "}"))
                .andReturn().getResponse().getStatus();
        assertThat(internal).as("internal link endpoint must not exist").isNotEqualTo(200);
        assertThat(tokenDao.findByUserIdAndChannelAndUsedAtIsNull(u.getId(), NotificationChannel.TELEGRAM))
                .hasSize(1);
    }

    @Test
    @DisplayName("Telegram: a re-issued token invalidates the previous one; expired and unknown tokens are INVALID")
    void telegramInvalidTokens() throws Exception {
        UserEntity u = newUser("FOREMAN", null);
        String first = telegramToken(u);
        String second = telegramToken(u);
        assertThat(second).isNotEqualTo(first);

        assertThat(sendStart(first, chatId())).contains("Link jest nieprawidłowy");
        assertThat(sendStart("totally-unknown-token-0123456789", chatId())).contains("Link jest nieprawidłowy");
        assertThat(sendStart("", chatId())).contains("Link jest nieprawidłowy");

        NotificationLinkTokenEntity live = tokenDao.findByUserIdAndChannelAndUsedAtIsNull(u.getId(),
                NotificationChannel.TELEGRAM).get(0);
        live.setExpiresAt(LocalDateTime.now().minusSeconds(1));
        entityManager.flush();
        assertThat(sendStart(second, chatId())).contains("Link jest nieprawidłowy");
        assertThat(channelDao.findByUserIdAndChannel(u.getId(), NotificationChannel.TELEGRAM)).isEmpty();
    }

    @Test
    @DisplayName("Telegram rebinding: the same chat linked by another user moves over, the previous owner is switched off")
    void telegramRebinding() throws Exception {
        UserEntity first = newUser("FOREMAN", null);
        UserEntity second = newUser("WORKER", null);
        String chat = chatId();
        assertThat(sendStart(telegramToken(first), chat)).contains("został połączony");
        assertThat(sendStart(telegramToken(second), chat)).contains("został połączony");
        entityManager.flush();
        entityManager.clear();

        UserNotificationChannelEntity old = channelDao.findByUserIdAndChannel(first.getId(),
                NotificationChannel.TELEGRAM).orElseThrow();
        assertThat(old.getAddress()).isNull();
        assertThat(old.isEnabled()).isFalse();
        assertThat(old.getLinkedAt()).isNull();
        UserNotificationChannelEntity now = channelDao.findByChannelAndAddress(NotificationChannel.TELEGRAM, chat)
                .orElseThrow();
        assertThat(now.getUser().getId()).isEqualTo(second.getId());
        assertThat(now.isEnabled()).isTrue();
    }

    @Test
    @DisplayName("DELETE link: unbinds, switches off, 204; the channel is not enableable again until re-linked")
    void unlink() throws Exception {
        UserEntity u = newUser("FOREMAN", null);
        assertThat(sendStart(telegramToken(u), chatId())).contains("został połączony");
        mockMvc.perform(delete("/api/notification-channels/TELEGRAM/link").with(as(u)))
                .andExpect(status().isNoContent());
        UserNotificationChannelEntity row = channelDao.findByUserIdAndChannel(u.getId(),
                NotificationChannel.TELEGRAM).orElseThrow();
        assertThat(row.getAddress()).isNull();
        assertThat(row.isEnabled()).isFalse();
        mockMvc.perform(put("/api/notification-channels/TELEGRAM").with(as(u))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
                .andExpect(status().isConflict());
        mockMvc.perform(delete("/api/notification-channels/EMAIL/link").with(as(u)))
                .andExpect(status().isBadRequest());
        mockMvc.perform(delete("/api/notification-channels/IN_APP/link").with(as(u)))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("issue: 10 tokens per hour per channel, the 11th is 429 with Retry-After; EMAIL / SMS cannot be linked")
    void rateLimitAndNonLinkable() throws Exception {
        UserEntity u = newUser("MANAGER", "+48123456789");
        for (int i = 0; i < 10; i++) {
            mockMvc.perform(post("/api/notification-channels/TELEGRAM/link-token").with(as(u)))
                    .andExpect(status().isOk());
        }
        mockMvc.perform(post("/api/notification-channels/TELEGRAM/link-token").with(as(u)))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "3600"))
                .andExpect(jsonPath("$.code", is("error.notificationChannel.tooManyLinkRequests")));
        // the limit is per channel
        mockMvc.perform(post("/api/notification-channels/WHATSAPP/link-token").with(as(u)))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/notification-channels/EMAIL/link-token").with(as(u)))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/notification-channels/SMS/link-token").with(as(u)))
                .andExpect(status().isBadRequest());
    }

    // ------------------------------------------------------------------ WhatsApp webhook (Req 6)

    @Test
    @DisplayName("WhatsApp: signed 'LINK <code>' links the number, replies in the user's locale, code is single-use")
    void whatsappHappyPath() throws Exception {
        UserEntity u = newUser("WORKER", null);
        String code = whatsappCode(u);
        assertThat(code).hasSize(8);
        String from = "whatsapp:" + number();

        signedWebhook("link " + code.toLowerCase(Locale.ROOT), from)
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<Response><Message>")))
                .andExpect(content().string(containsString("połączony")));

        UserNotificationChannelEntity row = channelDao.findByUserIdAndChannel(u.getId(),
                NotificationChannel.WHATSAPP).orElseThrow();
        assertThat(row.getAddress()).isEqualTo(from);
        assertThat(row.isEnabled()).isTrue();

        mockMvc.perform(get("/api/notification-channels").with(as(u)))
                .andExpect(jsonPath("$[2].channel").value("WHATSAPP"))
                .andExpect(jsonPath("$[2].linked").value(true))
                .andExpect(jsonPath("$[2].maskedAddress").value(containsString("•••")));

        signedWebhook("LINK " + code, from)
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Kod jest nieprawidłowy")));
    }

    @Test
    @DisplayName("WhatsApp: wrong code and non-LINK messages change nothing and get a bilingual reply")
    void whatsappInvalidAndHelp() throws Exception {
        UserEntity u = newUser("WORKER", null);
        String code = whatsappCode(u);
        String from = "whatsapp:" + number();

        signedWebhook("LINK ZZZZZZZZ", from).andExpect(status().isOk())
                .andExpect(content().string(containsString("Код недействителен")))
                .andExpect(content().string(containsString("Kod jest nieprawidłowy")));
        signedWebhook("hello there", from).andExpect(status().isOk())
                .andExpect(content().string(containsString("LINK")));
        assertThat(channelDao.findByUserIdAndChannel(u.getId(), NotificationChannel.WHATSAPP)).isEmpty();
        assertThat(tokenDao.findByUserIdAndChannelAndUsedAtIsNull(u.getId(), NotificationChannel.WHATSAPP))
                .hasSize(1);
        // a Telegram token cannot be consumed through WhatsApp
        UserEntity other = newUser("WORKER", null);
        String tg = telegramToken(other);
        signedWebhook("LINK " + tg.replaceAll("[^A-Za-z0-9]", "").substring(0, 12), from).andExpect(status().isOk())
                .andExpect(content().string(containsString("Kod jest nieprawidłowy")));
        assertThat(code).isNotBlank();
    }

    @Test
    @DisplayName("WhatsApp webhook: missing, wrong or foreign-URL signature is 403 and nothing is consumed")
    void whatsappBadSignature() throws Exception {
        UserEntity u = newUser("WORKER", null);
        String code = whatsappCode(u);
        String from = "whatsapp:" + number();
        String body = "LINK " + code;

        webhook(body, from, null).andExpect(status().isForbidden());
        webhook(body, from, "").andExpect(status().isForbidden());
        webhook(body, from, "AAAAAAAAAAAAAAAAAAAAAAAAAAA=").andExpect(status().isForbidden());
        webhook(body, from, signature("https://evil.example/api/public/twilio/whatsapp",
                Map.of("Body", body, "From", from))).andExpect(status().isForbidden());
        // signature of different params (tampered body)
        webhook(body, from, signature(WEBHOOK_URL, Map.of("Body", "LINK OTHER", "From", from)))
                .andExpect(status().isForbidden());

        assertThat(tokenDao.findByUserIdAndChannelAndUsedAtIsNull(u.getId(), NotificationChannel.WHATSAPP))
                .as("code unused after rejected requests").hasSize(1);
        assertThat(channelDao.findByUserIdAndChannel(u.getId(), NotificationChannel.WHATSAPP)).isEmpty();
        signedWebhook(body, from).andExpect(status().isOk());
        assertThat(channelDao.findByUserIdAndChannel(u.getId(), NotificationChannel.WHATSAPP)).isPresent();
    }

    @Test
    @DisplayName("WhatsApp rebinding: the same number linked by another user moves over, previous owner switched off")
    void whatsappRebinding() throws Exception {
        UserEntity first = newUser("WORKER", null);
        UserEntity second = newUser("CLIENT", null);
        String from = "whatsapp:" + number();
        signedWebhook("LINK " + whatsappCode(first), from).andExpect(status().isOk());
        signedWebhook("LINK " + whatsappCode(second), from).andExpect(status().isOk());
        entityManager.flush();
        entityManager.clear();

        UserNotificationChannelEntity old = channelDao.findByUserIdAndChannel(first.getId(),
                NotificationChannel.WHATSAPP).orElseThrow();
        assertThat(old.getAddress()).isNull();
        assertThat(old.isEnabled()).isFalse();
        assertThat(channelDao.findByChannelAndAddress(NotificationChannel.WHATSAPP, from).orElseThrow()
                .getUser().getId()).isEqualTo(second.getId());
    }
}
