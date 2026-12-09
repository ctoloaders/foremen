package com.foremen.controller.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.foremen.dao.MessageTemplateDao;
import com.foremen.dao.model.MessageTemplateEntity;
import com.foremen.service.messagetemplate.MessageTemplateService;
import com.foremen.testsupport.MockMvcSecurityConfig;

/**
 * FOR-05-07c task 6.4: admin API of message templates over the real filter chain and the real ABAC
 * interceptor (Testcontainers PostgreSQL): ADMIN only, 422 validation errors, and cache eviction after an
 * update. The {@code integration-test} profile builds the schema from JPA DDL and seeds no ABAC matrix, so
 * any non-ADMIN role has no grant on {@code MESSAGE_TEMPLATES} and must be refused.
 *
 * <p>Repeatability: every template key carries a per-run unique suffix and {@code @Transactional} rolls the
 * database back after each test.
 *
 * <p><b>Validates: Requirements 16.4, 17.1, 17.2, 17.3, 17.6, 15.3</b>
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(MockMvcSecurityConfig.class)
@Testcontainers
@ActiveProfiles("integration-test")
@Transactional
class MessageTemplateControllerIntegrationTest {

    private static final AtomicLong RUN = new AtomicLong(System.currentTimeMillis());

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
    private MessageTemplateDao dao;
    @Autowired
    private MessageTemplateService templates;
    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager entityManager;

    private MessageTemplateEntity template;
    private String key;

    @BeforeEach
    void seedTemplate() {
        key = "notification.it." + RUN.incrementAndGet();
        MessageTemplateEntity e = new MessageTemplateEntity();
        e.setKey(key);
        e.setTextRu("Старый текст {{project}}");
        e.setTextPl("Stary tekst {{project}}");
        e.setAllowedParams(List.of("project"));
        e.setWhatsappSync(true);
        template = dao.save(e);
        entityManager.flush();
        templates.evict(key);
    }

    private static String body(String ru, String pl) {
        return "{\"textRu\":\"" + ru + "\",\"textPl\":\"" + pl + "\"}";
    }

    // ------------------------------------------------------------------ ADMIN

    @Test
    @WithMockUser(username = "admin@foremen.com", roles = "ADMIN")
    @DisplayName("GET /api/message-templates: ADMIN gets the paged list with WhatsApp status per locale; query searches key and texts")
    void adminCanList() throws Exception {
        mockMvc.perform(get("/api/message-templates").param("query", key))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].key").value(key))
                .andExpect(jsonPath("$.content[0].allowedParams[0]").value("project"))
                .andExpect(jsonPath("$.content[0].whatsappStatusRu").value("NONE"))
                .andExpect(jsonPath("$.content[0].whatsappStatusPl").value("NONE"));

        mockMvc.perform(get("/api/message-templates").param("query", "Stary tekst"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].key", hasItem(key)));
        mockMvc.perform(get("/api/message-templates").param("query", "no-such-text-" + RUN.get()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    @WithMockUser(username = "admin@foremen.com", roles = "ADMIN")
    @DisplayName("PUT /api/message-templates/{id}: an update is saved and the cached text is evicted at once (R16.4)")
    void updateEvictsCache() throws Exception {
        Map<String, Object> params = Map.of("project", "Dom");
        assertThat(templates.render(key, Locale.forLanguageTag("ru"), params)).isEqualTo("Старый текст Dom");

        mockMvc.perform(put("/api/message-templates/{id}", template.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("Новый текст {{project}}", "Nowy tekst {{project}}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.textRu").value("Новый текст {{project}}"))
                .andExpect(jsonPath("$.textPl").value("Nowy tekst {{project}}"))
                .andExpect(jsonPath("$.key").value(key));

        assertThat(templates.render(key, Locale.forLanguageTag("ru"), params)).isEqualTo("Новый текст Dom");
        assertThat(templates.render(key, Locale.forLanguageTag("pl"), params)).isEqualTo("Nowy tekst Dom");
        assertThat(dao.findById(template.getId()).orElseThrow().getTextRu()).isEqualTo("Новый текст {{project}}");
    }

    @Test
    @WithMockUser(username = "admin@foremen.com", roles = "ADMIN")
    @DisplayName("PUT with an unknown placeholder: 422 error.messageTemplate.unknownPlaceholder, nothing saved, cache untouched")
    void unknownPlaceholderIs422() throws Exception {
        Map<String, Object> params = Map.of("project", "Dom");
        assertThat(templates.render(key, Locale.forLanguageTag("ru"), params)).isEqualTo("Старый текст Dom");

        mockMvc.perform(put("/api/message-templates/{id}", template.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("Новый {{ghost}}", "Nowy {{project}}")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code", is("error.messageTemplate.unknownPlaceholder")));

        assertThat(dao.findById(template.getId()).orElseThrow().getTextRu()).isEqualTo("Старый текст {{project}}");
        assertThat(templates.render(key, Locale.forLanguageTag("ru"), params)).isEqualTo("Старый текст Dom");
    }

    @Test
    @WithMockUser(username = "admin@foremen.com", roles = "ADMIN")
    @DisplayName("PUT with a blank text, a too long text and unbalanced braces: 422 with the matching codes")
    void otherValidationErrorsAre422() throws Exception {
        mockMvc.perform(put("/api/message-templates/{id}", template.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(" ", "ok")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code", is("error.messageTemplate.blank")));

        mockMvc.perform(put("/api/message-templates/{id}", template.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("x".repeat(MessageTemplateService.MAX_TEXT_LENGTH + 1), "ok")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code", is("error.messageTemplate.tooLong")));

        mockMvc.perform(put("/api/message-templates/{id}", template.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("open {{project", "ok")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code", is("error.messageTemplate.unbalanced")));
    }

    @Test
    @WithMockUser(username = "admin@foremen.com", roles = "ADMIN")
    @DisplayName("PUT of an unknown id: 404 error.messageTemplate.notFound")
    void unknownIdIs404() throws Exception {
        mockMvc.perform(put("/api/message-templates/{id}", Long.MAX_VALUE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("a", "b")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code", is("error.messageTemplate.notFound")));
    }

    @Test
    @WithMockUser(username = "admin@foremen.com", roles = "ADMIN")
    @DisplayName("POST /api/message-templates/{id}/sync: with Twilio not configured it answers available=false")
    void syncWithoutTwilioIsNoOp() throws Exception {
        mockMvc.perform(post("/api/message-templates/{id}/sync", template.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(false));
        mockMvc.perform(post("/api/message-templates/sync"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(false));
    }

    // -------------------------------------------------------------- non-ADMIN

    @Test
    @WithMockUser(username = "manager@foremen.com", roles = "MANAGER")
    @DisplayName("a non-ADMIN role has no grant on MESSAGE_TEMPLATES: list, update and sync are 403 (R15.3)")
    void nonAdminIsForbidden() throws Exception {
        mockMvc.perform(get("/api/message-templates")).andExpect(status().isForbidden());
        mockMvc.perform(put("/api/message-templates/{id}", template.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("Новый {{project}}", "Nowy {{project}}")))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/message-templates/sync")).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/message-templates/{id}/sync", template.getId()))
                .andExpect(status().isForbidden());

        assertThat(dao.findById(template.getId()).orElseThrow().getTextRu()).isEqualTo("Старый текст {{project}}");
    }

    @Test
    @DisplayName("an anonymous request is refused (401)")
    void anonymousIsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/message-templates")).andExpect(status().isUnauthorized());
    }
}
