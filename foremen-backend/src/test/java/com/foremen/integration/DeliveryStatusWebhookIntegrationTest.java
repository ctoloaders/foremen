package com.foremen.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.foremen.dao.NotificationDeliveryLogDao;
import com.foremen.dao.RoleDao;
import com.foremen.dao.UserDao;
import com.foremen.dao.model.DeliveryStatus;
import com.foremen.dao.model.NotificationChannel;
import com.foremen.dao.model.NotificationDeliveryLogEntity;
import com.foremen.dao.model.ProviderDeliveryStatus;
import com.foremen.dao.model.UserEntity;
import com.foremen.testsupport.MockMvcSecurityConfig;
import com.foremen.testsupport.WebhookTestSigning;

/**
 * FOR-05-07c task 9.7: end to end through the real filter chain, controllers, service and PostgreSQL: a delivery
 * log row with a {@code provider_message_id} gets {@code delivery_status} from the SendGrid and Twilio webhooks.
 *
 * <p>Repeatability: strategy = generator + teardown. Provider ids and e-mails carry a per-run id and
 * {@code @AfterEach} deletes the rows and users the test created.
 *
 * <p><b>Validates: Requirements 20.5, 20.6, 20.7, 20.8, 20.11, 20.12</b>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.liquibase.enabled=false",
        "foremen.bank-feed.stub.enabled=false",
        "foremen.bank-feed.saltedge.enabled=false",
        "foremen.bank-feed.sync.cron=-",
        "foremen.bank-feed.consent.sweep-cron=-"
})
@AutoConfigureMockMvc
@Import(MockMvcSecurityConfig.class)
@ActiveProfiles("integration-test")
@Testcontainers
@Tag("Feature: FOR-05-07c-notification-channels, task 9.7: delivery status webhooks end to end")
class DeliveryStatusWebhookIntegrationTest {

    private static final KeyPair SENDGRID_KEYS = WebhookTestSigning.generateEcKeyPair();
    private static final String TWILIO_TOKEN = "it-twilio-status-token";
    private static final String STATUS_URL = "https://api.example.test/api/public/twilio/status";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withUrlParam("stringtype", "unspecified");
    private static boolean migrated;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws Exception {
        if (!POSTGRES.isRunning()) {
            POSTGRES.start();
        }
        synchronized (DeliveryStatusWebhookIntegrationTest.class) {
            if (!migrated) {
                BankLedgerItSupport.migrate(POSTGRES);
                migrated = true;
            }
        }
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("foremen.notifications.sendgrid.event-webhook-public-key",
                () -> WebhookTestSigning.publicKeyBase64(SENDGRID_KEYS));
        registry.add("foremen.notifications.twilio.account-sid", () -> "ACit000000000000000000000000000000");
        registry.add("foremen.notifications.twilio.auth-token", () -> TWILIO_TOKEN);
        registry.add("foremen.notifications.twilio.status-callback-url", () -> STATUS_URL);
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private UserDao userDao;
    @Autowired private RoleDao roleDao;
    @Autowired private NotificationDeliveryLogDao logDao;
    @Autowired private PlatformTransactionManager txManager;
    @Autowired private JdbcTemplate jdbc;

    private final String runId = UUID.randomUUID().toString().substring(0, 8).toLowerCase(Locale.ROOT);
    private final List<Long> userIds = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (Long id : userIds) {
            jdbc.update("DELETE FROM notification_delivery_log WHERE user_id = ?", id);
            jdbc.update("DELETE FROM users WHERE id = ?", id);
        }
    }

    private NotificationDeliveryLogEntity logRow(NotificationChannel channel, String providerId) {
        return new TransactionTemplate(txManager).execute(s -> {
            UserEntity u = new UserEntity();
            u.setName("DeliveryStatus " + runId);
            u.setEmail("delivery-status+" + runId + "-" + userIds.size() + "@example.com");
            u.setRole(roleDao.findByCode("CLIENT").orElseThrow());
            u.setActive(true);
            u = userDao.save(u);
            userIds.add(u.getId());
            NotificationDeliveryLogEntity row = new NotificationDeliveryLogEntity();
            row.setUser(u);
            row.setChannel(channel);
            row.setStatus(DeliveryStatus.SENT);
            row.setBody("body-" + runId);
            row.setProviderMessageId(providerId);
            return logDao.save(row);
        });
    }

    private NotificationDeliveryLogEntity reload(Long id) {
        return logDao.findById(id).orElseThrow();
    }

    private MockHttpServletRequestBuilder sendGrid(String body, String signature, String timestamp) {
        MockHttpServletRequestBuilder b = post("/api/public/sendgrid/events")
                .contentType(MediaType.APPLICATION_JSON).content(body.getBytes(StandardCharsets.UTF_8));
        if (signature != null) {
            b.header("X-Twilio-Email-Event-Webhook-Signature", signature);
        }
        if (timestamp != null) {
            b.header("X-Twilio-Email-Event-Webhook-Timestamp", timestamp);
        }
        return b;
    }

    private MockHttpServletRequestBuilder signedSendGrid(String body) {
        String ts = String.valueOf(Instant.now().getEpochSecond());
        return sendGrid(body, WebhookTestSigning.sendGridSignature(SENDGRID_KEYS.getPrivate(), ts,
                body.getBytes(StandardCharsets.UTF_8)), ts);
    }

    @Test
    @DisplayName("SendGrid delivered event sets delivery_status; unknown ref in the batch answers 200; later DEFERRED is ignored")
    void sendGridEventUpdatesLogRow() throws Exception {
        String ref = "ref-" + runId;
        NotificationDeliveryLogEntity row = logRow(NotificationChannel.EMAIL, ref);
        long t = Instant.now().getEpochSecond();
        String body = "[{\"event\":\"delivered\",\"foremen_ref\":\"ghost-" + runId + "\",\"timestamp\":" + t + "},"
                + "{\"event\":\"delivered\",\"foremen_ref\":\"" + ref + "\",\"timestamp\":" + t + "}]";

        mockMvc.perform(signedSendGrid(body)).andExpect(status().isOk());

        NotificationDeliveryLogEntity after = reload(row.getId());
        assertThat(after.getDeliveryStatus()).isEqualTo(ProviderDeliveryStatus.DELIVERED);
        assertThat(after.getDeliveryStatusAt()).isNotNull();
        assertThat(after.getStatus()).isEqualTo(DeliveryStatus.SENT);

        String late = "[{\"event\":\"deferred\",\"foremen_ref\":\"" + ref + "\",\"timestamp\":" + (t + 30) + "}]";
        mockMvc.perform(signedSendGrid(late)).andExpect(status().isOk());
        assertThat(reload(row.getId()).getDeliveryStatus()).isEqualTo(ProviderDeliveryStatus.DELIVERED);
    }

    @Test
    @DisplayName("SendGrid webhook with a wrong signature answers 403 and leaves the row untouched")
    void sendGridRejectsBadSignature() throws Exception {
        String ref = "ref-bad-" + runId;
        NotificationDeliveryLogEntity row = logRow(NotificationChannel.EMAIL, ref);
        String body = "[{\"event\":\"bounce\",\"foremen_ref\":\"" + ref + "\"}]";
        String ts = String.valueOf(Instant.now().getEpochSecond());
        KeyPair other = WebhookTestSigning.generateEcKeyPair();

        mockMvc.perform(sendGrid(body, WebhookTestSigning.sendGridSignature(other.getPrivate(), ts,
                body.getBytes(StandardCharsets.UTF_8)), ts)).andExpect(status().isForbidden());
        mockMvc.perform(sendGrid(body, null, null)).andExpect(status().isForbidden());

        assertThat(reload(row.getId()).getDeliveryStatus()).isNull();
    }

    @Test
    @DisplayName("Twilio status callback with a valid signature sets delivery_status and error; an invalid one answers 403")
    void twilioCallbackUpdatesLogRow() throws Exception {
        String sid = "SM" + runId;
        NotificationDeliveryLogEntity row = logRow(NotificationChannel.SMS, sid);
        Map<String, String> params = new LinkedHashMap<>();
        params.put("MessageSid", sid);
        params.put("MessageStatus", "undelivered");
        params.put("ErrorCode", "30003");
        params.put("ErrorMessage", "Unreachable destination handset");

        MockHttpServletRequestBuilder bad = post("/api/public/twilio/status")
                .header("X-Twilio-Signature", "AAAAAAAAAAAAAAAAAAAAAAAAAAA=");
        params.forEach(bad::param);
        mockMvc.perform(bad).andExpect(status().isForbidden());
        assertThat(reload(row.getId()).getDeliveryStatus()).isNull();

        MockHttpServletRequestBuilder good = post("/api/public/twilio/status")
                .header("X-Twilio-Signature", WebhookTestSigning.twilioSignature(TWILIO_TOKEN, STATUS_URL, params));
        params.forEach(good::param);
        mockMvc.perform(good).andExpect(status().isOk());

        NotificationDeliveryLogEntity after = reload(row.getId());
        assertThat(after.getDeliveryStatus()).isEqualTo(ProviderDeliveryStatus.UNDELIVERED);
        assertThat(after.getDeliveryError()).isEqualTo("30003: Unreachable destination handset");
    }
}
