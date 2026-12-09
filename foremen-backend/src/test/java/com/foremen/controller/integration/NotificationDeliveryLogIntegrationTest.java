package com.foremen.controller.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.foremen.dao.RoleDao;
import com.foremen.dao.model.DeliveryStatus;
import com.foremen.dao.model.NotificationChannel;
import com.foremen.dao.model.NotificationDeliveryLogEntity;
import com.foremen.dao.model.RoleEntity;
import com.foremen.dao.model.UserEntity;
import com.foremen.testsupport.MockMvcSecurityConfig;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * FOR-05-07c task 6.2: the read-only delivery log API ({@code /api/notification-delivery-log}): user,
 * channel, status, text and date filters, display name of the recipient, newest first, read-only surface,
 * and ADMIN-only access.
 *
 * <p>The {@code integration-test} profile seeds no ABAC matrix, so any non-ADMIN role has no grant on
 * {@code NOTIFICATION_DELIVERY_LOG} and must be refused; the {@code 404} seed (ADMIN READ only) is checked
 * in {@code ChannelPolicyAndHelpersTest}.
 *
 * <p>Repeatability: every row carries a per-run marker in its text and is filtered by the run's user ids;
 * {@code @Transactional} rolls everything back.
 *
 * <p><b>Validates: Requirements 11.1, 11.4, 11.6, 13.5, 15.3</b>
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(MockMvcSecurityConfig.class)
@Testcontainers
@ActiveProfiles("integration-test")
@Transactional
class NotificationDeliveryLogIntegrationTest {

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
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private RoleDao roleDao;
    @PersistenceContext
    private EntityManager entityManager;

    private String marker;
    private UserEntity anna;
    private UserEntity bob;
    private NotificationDeliveryLogEntity annaEmailSent;
    private NotificationDeliveryLogEntity annaTelegramFailed;
    private NotificationDeliveryLogEntity bobSmsSent;

    @BeforeEach
    void seed() {
        marker = "run" + RUN.incrementAndGet();
        RoleEntity role = roleDao.findByCode("WORKER").orElseGet(() -> {
            RoleEntity r = new RoleEntity();
            r.setCode("WORKER");
            r.setNameRU("WORKER");
            r.setNamePL("WORKER");
            entityManager.persist(r);
            return r;
        });
        anna = user("Anna " + marker, role);
        bob = user("Bob " + marker, role);
        annaEmailSent = log(anna, NotificationChannel.EMAIL, DeliveryStatus.SENT, "Hello " + marker, null,
                LocalDateTime.of(2030, 1, 10, 10, 0));
        annaTelegramFailed = log(anna, NotificationChannel.TELEGRAM, DeliveryStatus.FAILED, "Ping " + marker,
                "Telegram HTTP 403", LocalDateTime.of(2030, 1, 11, 10, 0));
        bobSmsSent = log(bob, NotificationChannel.SMS, DeliveryStatus.SENT, "Short " + marker, null,
                LocalDateTime.of(2030, 1, 12, 10, 0));
        entityManager.flush();
        entityManager.clear();
    }

    private UserEntity user(String name, RoleEntity role) {
        UserEntity u = new UserEntity();
        u.setName(name);
        u.setEmail(name.replace(' ', '.').toLowerCase(Locale.ROOT) + "@example.com");
        u.setRole(role);
        entityManager.persist(u);
        return u;
    }

    private NotificationDeliveryLogEntity log(UserEntity u, NotificationChannel channel, DeliveryStatus status,
                                              String body, String error, LocalDateTime at) {
        NotificationDeliveryLogEntity e = new NotificationDeliveryLogEntity();
        e.setUser(u);
        e.setChannel(channel);
        e.setStatus(status);
        e.setBody(body);
        e.setErrorMessage(error);
        e.setCreatedAt(at);
        entityManager.persist(e);
        return e;
    }

    private org.springframework.test.web.servlet.ResultActions query(String filter) throws Exception {
        return mockMvc.perform(get("/api/notification-delivery-log").param("query", filter)
                .param("page", "0").param("size", "50"));
    }

    @Test
    @WithMockUser(username = "admin@foremen.com", roles = "ADMIN")
    @DisplayName("ADMIN: newest first, each row carries the recipient id and display name")
    void adminListsNewestFirstWithUserName() throws Exception {
        query("body~ct~" + marker)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.content[*].id", contains(
                        bobSmsSent.getId().intValue(), annaTelegramFailed.getId().intValue(),
                        annaEmailSent.getId().intValue())))
                .andExpect(jsonPath("$.content[0].user.id").value(bob.getId()))
                .andExpect(jsonPath("$.content[0].user.name").value("Bob " + marker))
                .andExpect(jsonPath("$.content[0].channel").value("SMS"))
                .andExpect(jsonPath("$.content[1].status").value("FAILED"))
                .andExpect(jsonPath("$.content[1].errorMessage").value("Telegram HTTP 403"))
                .andExpect(jsonPath("$.content[2].body").value("Hello " + marker));
    }

    @Test
    @WithMockUser(username = "admin@foremen.com", roles = "ADMIN")
    @DisplayName("filters: user (reference), channel, status, text contains")
    void filters() throws Exception {
        query("user.id==" + anna.getId())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[*].channel", containsInAnyOrder("EMAIL", "TELEGRAM")));
        query("user.id==" + anna.getId() + " AND channel==TELEGRAM")
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(annaTelegramFailed.getId()));
        query("body~ct~" + marker + " AND status==SENT")
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[*].channel", containsInAnyOrder("EMAIL", "SMS")));
        query("body~ct~" + marker.toUpperCase(Locale.ROOT) + " AND body~ct~ping")
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].channel").value("TELEGRAM"));
        query("user.id==" + bob.getId() + " AND channel==EMAIL")
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    @WithMockUser(username = "admin@foremen.com", roles = "ADMIN")
    @DisplayName("date filter: createdAt range selects only the rows inside it")
    void dateFilter() throws Exception {
        query("user.id~in~" + anna.getId() + "," + bob.getId() + " AND createdAt>=2030-01-11T00:00:00")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2));
    }

    @Test
    @WithMockUser(username = "admin@foremen.com", roles = "ADMIN")
    @DisplayName("the log is read-only: no write endpoint exists")
    void readOnly() throws Exception {
        mockMvc.perform(post("/api/notification-delivery-log").contentType("application/json").content("{}"))
                .andExpect(status().is4xxClientError());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .delete("/api/notification-delivery-log/{id}", annaEmailSent.getId()))
                .andExpect(status().is4xxClientError());
        assertThat(entityManager.find(NotificationDeliveryLogEntity.class, annaEmailSent.getId())).isNotNull();
    }

    @Test
    @WithMockUser(username = "manager@foremen.com", roles = "MANAGER")
    @DisplayName("a non-ADMIN role has no grant on NOTIFICATION_DELIVERY_LOG: list and read are 403")
    void nonAdminIsForbidden() throws Exception {
        mockMvc.perform(get("/api/notification-delivery-log")).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/notification-delivery-log/{id}", annaEmailSent.getId()))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("an anonymous request is 401")
    void anonymousIsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/notification-delivery-log")).andExpect(status().isUnauthorized());
    }
}
