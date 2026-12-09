package com.foremen.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.foremen.dao.RoleDao;
import com.foremen.dao.UserDao;
import com.foremen.dao.UserNotificationChannelDao;
import com.foremen.dao.model.NotificationChannel;
import com.foremen.dao.model.NotificationEntity;
import com.foremen.dao.model.UserEntity;
import com.foremen.dao.model.UserNotificationChannelEntity;
import com.foremen.service.notification.channel.EmailChannelSender;
import com.foremen.service.notification.channel.SendResult;
import com.foremen.service.notification.channel.SmsChannelSender;
import com.foremen.service.notification.channel.TelegramChannelSender;
import com.foremen.service.notification.channel.WhatsAppChannelSender;
import com.foremen.service.offer.NotificationService;

/**
 * FOR-05-07c task 6.1: the whole fan-out through the real context and database: {@code
 * NotificationService.create} commits the row, the AFTER_COMMIT listener hands the work to the
 * {@code notificationChannelExecutor}, the fan-out reads real preferences, calls the (stubbed) senders and
 * writes {@code notification_delivery_log} rows in their own transactions. Only the four provider senders
 * are replaced by stubs.
 *
 * <p>Repeatability: strategy = generator + teardown. Emails, addresses and names carry a per-run id, and
 * {@code @AfterEach} deletes the log rows, preferences, notifications and users the test created.
 *
 * <p><b>Validates: Requirements 7.4, 7.5, 7.6, 7.10, 10.1</b>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.liquibase.enabled=false",
        "foremen.bank-feed.stub.enabled=false",
        "foremen.bank-feed.saltedge.enabled=false",
        "foremen.bank-feed.sync.cron=-",
        "foremen.bank-feed.consent.sweep-cron=-"
})
@ActiveProfiles("integration-test")
@Testcontainers
@Tag("Feature: FOR-05-07c-notification-channels, task 6.1: fan-out integration")
class NotificationFanOutIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withUrlParam("stringtype", "unspecified");

    private static boolean migrated;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws Exception {
        if (!POSTGRES.isRunning()) {
            POSTGRES.start();
        }
        synchronized (NotificationFanOutIntegrationTest.class) {
            if (!migrated) {
                BankLedgerItSupport.migrate(POSTGRES);
                migrated = true;
            }
        }
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @MockitoBean private EmailChannelSender email;
    @MockitoBean private TelegramChannelSender telegram;
    @MockitoBean private WhatsAppChannelSender whatsapp;
    @MockitoBean private SmsChannelSender sms;

    @Autowired private NotificationService notificationService;
    @Autowired private UserDao userDao;
    @Autowired private RoleDao roleDao;
    @Autowired private UserNotificationChannelDao channelDao;
    @Autowired private PlatformTransactionManager txManager;
    @Autowired private JdbcTemplate jdbc;

    private final String runId = UUID.randomUUID().toString().substring(0, 8).toLowerCase(Locale.ROOT);
    private final java.util.List<Long> userIds = new java.util.ArrayList<>();
    private int seq;

    @BeforeEach
    void stubSenders() {
        stub(email, NotificationChannel.EMAIL);
        stub(telegram, NotificationChannel.TELEGRAM);
        stub(whatsapp, NotificationChannel.WHATSAPP);
        stub(sms, NotificationChannel.SMS);
    }

    private static void stub(com.foremen.service.notification.channel.NotificationChannelSender s,
                             NotificationChannel channel) {
        when(s.channel()).thenReturn(channel);
        when(s.isConfigured()).thenReturn(true);
        when(s.send(any(), any(), any())).thenReturn(SendResult.ok());
    }

    @AfterEach
    void cleanUp() {
        for (Long id : userIds) {
            jdbc.update("DELETE FROM notification_delivery_log WHERE user_id = ?", id);
            jdbc.update("DELETE FROM user_notification_channels WHERE user_id = ?", id);
            jdbc.update("DELETE FROM notifications WHERE recipient_id = ?", id);
            jdbc.update("DELETE FROM users WHERE id = ?", id);
        }
    }

    @Test
    @DisplayName("failing and throwing providers are logged FAILED, the others SENT; an unavailable channel gets no row")
    void fanOutIsolatesFailuresAndLogsEveryAttempt() throws Exception {
        UserEntity client = user("CLIENT", "+48123456789");
        prefs(client, NotificationChannel.TELEGRAM, true, "tg-" + runId);
        prefs(client, NotificationChannel.WHATSAPP, true, "whatsapp:+48" + Math.abs(runId.hashCode() % 1_000_000_00 + 100_000_000));
        prefs(client, NotificationChannel.SMS, true, null);

        when(telegram.send(any(), any(), any())).thenThrow(new IllegalStateException("telegram down"));
        when(whatsapp.send(any(), any(), any())).thenReturn(SendResult.failed("window closed"));

        NotificationEntity n = notificationService.create(client.getId(), "notification.generic", Map.of(),
                "body-" + runId, "/projects");

        List<Map<String, Object>> rows = awaitLog(client.getId(), 4);
        assertThat(rows).hasSize(4);
        assertThat(statusOf(rows, "EMAIL")).isEqualTo("SENT");
        assertThat(statusOf(rows, "SMS")).isEqualTo("SENT");
        assertThat(statusOf(rows, "TELEGRAM")).isEqualTo("FAILED");
        assertThat(statusOf(rows, "WHATSAPP")).isEqualTo("FAILED");
        assertThat(rows).allSatisfy(r -> {
            assertThat(((Number) r.get("notification_id")).longValue()).isEqualTo(n.getId());
            assertThat((String) r.get("body")).contains("body-" + runId);
        });
        assertThat(rows.stream().filter(r -> "WHATSAPP".equals(r.get("channel"))).findFirst().orElseThrow()
                .get("error_message")).isEqualTo("window closed");
        verify(email).send(any(), any(), any());
        verify(telegram).send(any(), any(), any());
        verify(whatsapp).send(any(), any(), any());
        verify(sms).send(any(), any(), any());
    }

    @Test
    @DisplayName("SMS is never attempted for a non CLIENT/MANAGER role and a disabled or unlinked channel is skipped silently")
    void unavailableChannelsAreSkippedWithoutLog() throws Exception {
        UserEntity foreman = user("FOREMAN", "+48123456789");
        prefs(foreman, NotificationChannel.SMS, true, null);            // enabled but role not allowed
        prefs(foreman, NotificationChannel.TELEGRAM, true, null);        // enabled but not linked
        prefs(foreman, NotificationChannel.WHATSAPP, false, "whatsapp:+48" + Math.abs(runId.hashCode() % 1_000_000_00 + 200_000_000)); // linked but disabled

        notificationService.create(foreman.getId(), "notification.generic", Map.of(), null, null);

        List<Map<String, Object>> rows = awaitLog(foreman.getId(), 1);
        Thread.sleep(500); // give a wrongly attempted channel the chance to show up
        rows = logRows(foreman.getId());
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("channel")).isEqualTo("EMAIL");
        verify(sms, never()).send(any(), any(), any());
        verify(telegram, never()).send(any(), any(), any());
        verify(whatsapp, never()).send(any(), any(), any());
    }

    @Test
    @DisplayName("a channel that is not configured is skipped without a log row")
    void notConfiguredIsSkipped() throws Exception {
        when(email.isConfigured()).thenReturn(false);
        UserEntity client = user("CLIENT", "+48123456789");
        prefs(client, NotificationChannel.SMS, true, null);

        notificationService.create(client.getId(), "notification.generic", Map.of(), null, null);

        awaitLog(client.getId(), 1);
        Thread.sleep(500);
        List<Map<String, Object>> rows = logRows(client.getId());
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("channel")).isEqualTo("SMS");
        verify(email, never()).send(any(), any(), any());
    }

    // ------------------------------------------------------------------ helpers

    private String statusOf(List<Map<String, Object>> rows, String channel) {
        return (String) rows.stream().filter(r -> channel.equals(r.get("channel"))).findFirst().orElseThrow()
                .get("status");
    }

    private List<Map<String, Object>> logRows(Long userId) {
        return jdbc.queryForList(
                "SELECT notification_id, channel, status, body, error_message FROM notification_delivery_log "
                        + "WHERE user_id = ? ORDER BY id", userId);
    }

    private List<Map<String, Object>> awaitLog(Long userId, int expected) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 15_000;
        List<Map<String, Object>> rows = logRows(userId);
        while (rows.size() < expected && System.currentTimeMillis() < deadline) {
            Thread.sleep(100);
            rows = logRows(userId);
        }
        return rows;
    }

    private UserEntity user(String roleCode, String phone) {
        int n = ++seq;
        UserEntity saved = new TransactionTemplate(txManager).execute(s -> {
            UserEntity u = new UserEntity();
            u.setName("Fanout " + roleCode + " " + n);
            u.setEmail("fanout+" + runId + "-" + n + "@example.com");
            u.setPhone(phone);
            u.setRole(roleDao.findByCode(roleCode).orElseThrow());
            u.setActive(true);
            return userDao.save(u);
        });
        userIds.add(saved.getId());
        return saved;
    }

    private void prefs(UserEntity user, NotificationChannel channel, boolean enabled, String address) {
        new TransactionTemplate(txManager).executeWithoutResult(s -> {
            UserNotificationChannelEntity row = new UserNotificationChannelEntity();
            row.setUser(userDao.findById(user.getId()).orElseThrow());
            row.setChannel(channel);
            row.setEnabled(enabled);
            row.setAddress(address);
            channelDao.save(row);
        });
    }
}
