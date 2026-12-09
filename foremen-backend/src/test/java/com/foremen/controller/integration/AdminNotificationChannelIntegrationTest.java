package com.foremen.controller.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.foremen.dao.RoleDao;
import com.foremen.dao.UserNotificationChannelDao;
import com.foremen.dao.model.NotificationChannel;
import com.foremen.dao.model.RoleEntity;
import com.foremen.dao.model.UserEntity;
import com.foremen.dao.model.UserNotificationChannelEntity;
import com.foremen.service.audit.AuditLogDao;
import com.foremen.service.audit.AuditLogEntity;
import com.foremen.testsupport.MockMvcSecurityConfig;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceContext;

/**
 * FOR-05-07c task 12.4 (Requirement 21): {@code /api/admin/notification-channels}. Boots the full context,
 * which also validates the JPQL of {@code UserDao.searchActiveForChannelAdmin}.
 *
 * <p>The {@code integration-test} profile seeds no ABAC matrix, so only the exact {@code ADMIN} role passes
 * the permission evaluator; any other role has no grant on {@code NOTIFICATION_CHANNELS_ADMIN} and gets 403.
 * Telegram and SMS (Twilio {@code sms-from}) providers are configured; WhatsApp is not (PROVIDER_OFF).
 *
 * <p>Repeatability: unique per-run marker in user names and e-mails; {@code @Transactional} rolls back.
 *
 * <p><b>Validates: Requirements 21.2-21.10, 21.14, 21.15</b>
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(MockMvcSecurityConfig.class)
@Testcontainers
@ActiveProfiles("integration-test")
@Transactional
class AdminNotificationChannelIntegrationTest {

    private static final String BASE = "/api/admin/notification-channels";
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
        registry.add("spring.jpa.properties.hibernate.generate_statistics", () -> "true");
        registry.add("foremen.notifications.telegram.bot-token", () -> "it-bot-token");
        registry.add("foremen.notifications.twilio.account-sid", () -> "ACit000000000000000000000000000000");
        registry.add("foremen.notifications.twilio.auth-token", () -> "it-twilio-auth-token");
        registry.add("foremen.notifications.twilio.sms-from", () -> "+48500000000");
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private RoleDao roleDao;
    @Autowired
    private UserNotificationChannelDao channelDao;
    @Autowired
    private AuditLogDao auditLogDao;
    @Autowired
    private EntityManagerFactory entityManagerFactory;
    @PersistenceContext
    private EntityManager entityManager;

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

    private UserEntity newUser(String marker, String label, String roleCode, String phone, boolean active) {
        long n = RUN.incrementAndGet();
        UserEntity u = new UserEntity();
        u.setName(label + " " + marker);
        u.setEmail("secret" + n + "@example.com");
        u.setPhone(phone);
        u.setRole(role(roleCode));
        u.setLocale(Locale.forLanguageTag("pl"));
        u.setActive(active);
        entityManager.persist(u);
        entityManager.flush();
        return u;
    }

    private static String marker() {
        return "ncadm" + RUN.incrementAndGet();
    }

    private static RequestPostProcessor admin() {
        return user("1").roles("ADMIN");
    }

    private ResultActions list(String marker, String... extra) throws Exception {
        var req = get(BASE).with(admin()).param("query", marker);
        boolean sized = false;
        for (int i = 0; i + 1 < extra.length; i += 2) {
            sized |= "size".equals(extra[i]);
            req = req.param(extra[i], extra[i + 1]);
        }
        if (!sized) {
            req = req.param("size", "100");
        }
        return mockMvc.perform(req);
    }

    private ResultActions toggle(UserEntity u, String channel, boolean enabled) throws Exception {
        return mockMvc.perform(put(BASE + "/{id}/{ch}", u.getId(), channel).with(admin())
                .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":" + enabled + "}"));
    }

    private long notificationCount() {
        return entityManager.createQuery("select count(n) from NotificationEntity n", Long.class)
                .getSingleResult();
    }

    // ------------------------------------------------------------------ list

    @Test
    @DisplayName("list: no addresses/phones/e-mails/chat ids, availability flags and unavailableReason")
    void listFlagsAndNoSensitiveData() throws Exception {
        String m = marker();
        UserEntity mgr = newUser(m, "Mgr", "MANAGER", "+48123456789", true);
        UserEntity noPhone = newUser(m, "NoPhone", "CLIENT", null, true);
        UserEntity worker = newUser(m, "Worker", "WORKER", "+48123456780", true);
        UserNotificationChannelEntity tg = new UserNotificationChannelEntity();
        tg.setUser(mgr);
        tg.setChannel(NotificationChannel.TELEGRAM);
        tg.setAddress("777123456");
        tg.setEnabled(true);
        channelDao.save(tg);
        entityManager.flush();
        entityManager.clear();

        String body = list(m, "sort", "name,asc")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(content().string(not(containsString("@example.com"))))
                .andExpect(content().string(not(containsString("123456789"))))
                .andExpect(content().string(not(containsString("777123456"))))
                .andExpect(content().string(not(containsString("+48"))))
                // Mgr (index 0, sorted by name: "Mgr" < "NoPhone" < "Worker")
                .andExpect(jsonPath("$.content[0].userId").value(mgr.getId()))
                .andExpect(jsonPath("$.content[0].role").value("MANAGER"))
                .andExpect(jsonPath("$.content[0].channels.EMAIL.enabled").value(true))
                .andExpect(jsonPath("$.content[0].channels.EMAIL.available").value(true))
                .andExpect(jsonPath("$.content[0].channels.TELEGRAM.enabled").value(true))
                .andExpect(jsonPath("$.content[0].channels.TELEGRAM.linked").value(true))
                .andExpect(jsonPath("$.content[0].channels.WHATSAPP.linked").value(false))
                .andExpect(jsonPath("$.content[0].channels.WHATSAPP.available").value(false))
                .andExpect(jsonPath("$.content[0].channels.WHATSAPP.unavailableReason").value("PROVIDER_OFF"))
                .andExpect(jsonPath("$.content[0].channels.SMS.available").value(true))
                .andExpect(jsonPath("$.content[0].channels.SMS.hasValidPhone").value(true))
                .andExpect(jsonPath("$.content[0].channels.SMS.unavailableReason").doesNotExist())
                // CLIENT without phone
                .andExpect(jsonPath("$.content[1].userId").value(noPhone.getId()))
                .andExpect(jsonPath("$.content[1].channels.SMS.hasValidPhone").value(false))
                .andExpect(jsonPath("$.content[1].channels.SMS.unavailableReason").value("NO_PHONE"))
                // WORKER: SMS not allowed for the role
                .andExpect(jsonPath("$.content[2].userId").value(worker.getId()))
                .andExpect(jsonPath("$.content[2].channels.SMS.available").value(false))
                .andExpect(jsonPath("$.content[2].channels.SMS.unavailableReason").value("ROLE"))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("address").doesNotContain("phone\"");
    }

    @Test
    @DisplayName("list: search by name and e-mail, role filter, inactive users hidden, paging")
    void searchRoleFilterPaging() throws Exception {
        String m = marker();
        UserEntity a = newUser(m, "Alpha", "MANAGER", null, true);
        UserEntity b = newUser(m, "Beta", "WORKER", null, true);
        newUser(m, "Gamma", "WORKER", null, true);
        newUser(m, "Inactive", "WORKER", null, false);
        entityManager.clear();

        list(m).andExpect(jsonPath("$.totalElements").value(3));
        list(m, "role", "WORKER").andExpect(jsonPath("$.totalElements").value(2));
        // search by name part
        mockMvc.perform(get(BASE).with(admin()).param("query", "beta " + m))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].userId").value(b.getId()));
        // search by e-mail
        String email = entityManager.find(UserEntity.class, a.getId()).getEmail();
        mockMvc.perform(get(BASE).with(admin()).param("query", email.toUpperCase(Locale.ROOT)))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].userId").value(a.getId()));
        // paging
        list(m, "size", "2", "page", "1", "sort", "name,asc")
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.content", hasSize(1)));
    }

    @Test
    @DisplayName("list: statement count does not grow with the number of users (two queries per page)")
    void noNPlusOne() throws Exception {
        String small = marker();
        String many = marker();
        for (int i = 0; i < 2; i++) {
            newUser(small, "U" + i, "WORKER", null, true);
        }
        for (int i = 0; i < 30; i++) {
            newUser(many, "U" + i, "WORKER", null, true);
        }
        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);
        list(small).andExpect(status().isOk()); // warm-up
        long few = measure(stats, small);
        long lots = measure(stats, many);
        assertThat(lots).as("statements for 30 users vs 2 users").isEqualTo(few);
    }

    private long measure(Statistics stats, String marker) throws Exception {
        entityManager.flush();
        entityManager.clear();
        stats.clear();
        list(marker).andExpect(status().isOk());
        return stats.getPrepareStatementCount();
    }

    // ------------------------------------------------------------------ PUT rules

    @Test
    @DisplayName("EMAIL can be turned off and on; audit row has before/after; the user gets no notification")
    void emailToggleWritesAuditAndNoNotification() throws Exception {
        UserEntity u = newUser(marker(), "Em", "WORKER", null, true);
        long notificationsBefore = notificationCount();

        toggle(u, "EMAIL", false).andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.available").value(true));
        toggle(u, "email", true).andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(true));

        List<AuditLogEntity> audit = auditLogDao.findByEntityClassAndEntityIdOrderByPerformedAtAsc(
                "USER_NOTIFICATION_CHANNEL", u.getId());
        assertThat(audit).hasSize(2);
        assertThat(audit.get(0).getSnapshotBefore()).contains("true").contains("EMAIL");
        assertThat(audit.get(0).getSnapshotAfter()).contains("false").contains("EMAIL");
        assertThat(audit.get(1).getSnapshotBefore()).contains("false");
        assertThat(audit.get(1).getSnapshotAfter()).contains("true");
        assertThat(audit.get(0).getPerformedBy()).isEqualTo("1");
        assertThat(audit.get(0).getOperation()).isEqualTo("UPDATE");
        assertThat(notificationCount()).isEqualTo(notificationsBefore);
    }

    @Test
    @DisplayName("SMS enable: 403 role, 422 phone, success; disable always allowed")
    void smsRules() throws Exception {
        String m = marker();
        UserEntity worker = newUser(m, "W", "WORKER", "+48123456789", true);
        UserEntity noPhone = newUser(m, "NP", "MANAGER", "abc", true);
        UserEntity ok = newUser(m, "OK", "CLIENT", "123456789", true);

        toggle(worker, "SMS", true).andExpect(status().isForbidden());
        toggle(noPhone, "SMS", true).andExpect(status().isUnprocessableEntity());
        toggle(ok, "SMS", true).andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(true));
        assertThat(channelDao.findByUserIdAndChannel(ok.getId(), NotificationChannel.SMS))
                .get().extracting(UserNotificationChannelEntity::isEnabled).isEqualTo(true);

        // disable always: even for a role / phone that could not enable it
        toggle(worker, "SMS", false).andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(false));
        toggle(noPhone, "SMS", false).andExpect(status().isOk());
        toggle(ok, "SMS", false).andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(false));
    }

    @Test
    @DisplayName("TELEGRAM/WHATSAPP: enabling is 403 adminCannotEnable; disabling keeps the address")
    void linkableChannels() throws Exception {
        UserEntity u = newUser(marker(), "Lk", "WORKER", null, true);
        UserNotificationChannelEntity tg = new UserNotificationChannelEntity();
        tg.setUser(u);
        tg.setChannel(NotificationChannel.TELEGRAM);
        tg.setAddress("555000111");
        tg.setEnabled(true);
        channelDao.save(tg);
        entityManager.flush();
        entityManager.clear();

        toggle(u, "TELEGRAM", true).andExpect(status().isForbidden());
        toggle(u, "WHATSAPP", true).andExpect(status().isForbidden());
        toggle(u, "TELEGRAM", false).andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.linked").value(true));
        entityManager.flush();
        entityManager.clear();
        UserNotificationChannelEntity row = channelDao.findByUserIdAndChannel(u.getId(), NotificationChannel.TELEGRAM)
                .orElseThrow();
        assertThat(row.isEnabled()).isFalse();
        assertThat(row.getAddress()).isEqualTo("555000111");
        // disabling a never-linked WhatsApp is allowed too
        toggle(u, "WHATSAPP", false).andExpect(status().isOk());
    }

    @Test
    @DisplayName("IN_APP and unknown channel are 400; unknown and inactive user are 404; missing body is 400")
    void invalidInputs() throws Exception {
        UserEntity u = newUser(marker(), "In", "WORKER", null, true);
        UserEntity inactive = newUser(marker(), "Off", "WORKER", null, false);
        toggle(u, "IN_APP", false).andExpect(status().isBadRequest());
        toggle(u, "FAX", false).andExpect(status().isBadRequest());
        mockMvc.perform(put(BASE + "/{id}/EMAIL", 987_654_321L).with(admin())
                .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
                .andExpect(status().isNotFound());
        toggle(inactive, "EMAIL", false).andExpect(status().isNotFound());
        mockMvc.perform(put(BASE + "/{id}/EMAIL", u.getId()).with(admin())
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
    }

    // ------------------------------------------------------------------ access

    @Test
    @DisplayName("non-ADMIN roles are 403 on list and PUT; anonymous is 401")
    void adminOnly() throws Exception {
        UserEntity u = newUser(marker(), "Ac", "WORKER", null, true);
        for (String role : new String[] {"MANAGER", "FOREMAN", "WORKER", "CLIENT"}) {
            RequestPostProcessor as = user("2").roles(role);
            mockMvc.perform(get(BASE).with(as)).andExpect(status().isForbidden());
            mockMvc.perform(put(BASE + "/{id}/EMAIL", u.getId()).with(as)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
                    .andExpect(status().isForbidden());
        }
        mockMvc.perform(get(BASE)).andExpect(status().isUnauthorized());
        assertThat(channelDao.findByUserIdAndChannel(u.getId(), NotificationChannel.EMAIL)).isEmpty();
    }
}
