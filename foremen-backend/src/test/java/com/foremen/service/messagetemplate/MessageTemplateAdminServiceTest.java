package com.foremen.service.messagetemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;

import com.foremen.dao.MessageTemplateDao;
import com.foremen.dao.MessageTemplateWhatsAppDao;
import com.foremen.dao.model.MessageTemplateEntity;
import com.foremen.dao.model.MessageTemplateWhatsAppEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.messagetemplate.MessageTemplateAdminService.MessageTemplateView;
import com.foremen.service.messagetemplate.MessageTemplateAdminService.UpdateRequest;
import com.foremen.service.notification.channel.WhatsAppTemplateStatus;

/**
 * FOR-05-07c task 6.4: validation errors, cache eviction, the update event and the per-locale WhatsApp
 * status of the admin service (the HTTP layer is covered by {@code MessageTemplateControllerIntegrationTest}).
 *
 * <p><b>Validates: Requirements 16.4, 17.1, 17.2, 17.3, 17.6</b>
 */
class MessageTemplateAdminServiceTest {

    private MessageTemplateDao dao;
    private MessageTemplateWhatsAppDao whatsAppDao;
    private MessageTemplateService templates;
    private ApplicationEventPublisher events;
    private MessageTemplateAdminService service;
    private MessageTemplateEntity entity;

    @BeforeEach
    void setUp() {
        dao = mock(MessageTemplateDao.class);
        whatsAppDao = mock(MessageTemplateWhatsAppDao.class);
        events = mock(ApplicationEventPublisher.class);
        templates = new MessageTemplateService(dao);
        service = new MessageTemplateAdminService(dao, whatsAppDao, templates, events);

        entity = new MessageTemplateEntity();
        entity.setId(5L);
        entity.setKey("notification.test.k");
        entity.setTextRu("Старый {{project}}");
        entity.setTextPl("Stary {{project}}");
        entity.setAllowedParams(List.of("project"));
        when(dao.findById(5L)).thenReturn(Optional.of(entity));
        when(dao.findByKey("notification.test.k")).thenReturn(Optional.of(entity));
        when(dao.save(any(MessageTemplateEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(whatsAppDao.findByTemplateId(5L)).thenReturn(List.of());
    }

    private ForemenApiException rejected(UpdateRequest request) {
        return (ForemenApiException) org.assertj.core.api.Assertions.catchThrowable(() -> service.update(5L, request));
    }

    // -------------------------------------------------------------- validation

    @Test
    @DisplayName("blank text: 422 error.messageTemplate.blank on the offending field, nothing saved")
    void blankText() {
        ForemenApiException ex = rejected(new UpdateRequest("  ", "ok {{project}}", null));

        assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(ex.getMessageCode()).isEqualTo(MessageTemplateAdminService.ERR_BLANK);
        assertThat(ex.getField()).isEqualTo("textRu");
        verify(dao, never()).save(any());
        verify(events, never()).publishEvent(any(Object.class));
    }

    @Test
    @DisplayName("text over 900 characters: 422 error.messageTemplate.tooLong")
    void tooLong() {
        ForemenApiException ex = rejected(new UpdateRequest("ok",
                "x".repeat(MessageTemplateService.MAX_TEXT_LENGTH + 1), null));

        assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(ex.getMessageCode()).isEqualTo(MessageTemplateAdminService.ERR_TOO_LONG);
        assertThat(ex.getField()).isEqualTo("textPl");
    }

    @Test
    @DisplayName("unbalanced braces: 422 error.messageTemplate.unbalanced")
    void unbalanced() {
        ForemenApiException ex = rejected(new UpdateRequest("open {{project", "ok", null));

        assertThat(ex.getMessageCode()).isEqualTo(MessageTemplateAdminService.ERR_UNBALANCED);
        assertThat(ex.getField()).isEqualTo("textRu");
    }

    @Test
    @DisplayName("unknown placeholder: 422 error.messageTemplate.unknownPlaceholder names the placeholder")
    void unknownPlaceholder() {
        ForemenApiException ex = rejected(new UpdateRequest("ok", "{{project}} {{ghost}} {{phantom}}", null));

        assertThat(ex.getMessageCode()).isEqualTo(MessageTemplateAdminService.ERR_UNKNOWN_PLACEHOLDER);
        assertThat(ex.getField()).isEqualTo("textPl");
        assertThat(ex.getParams()).containsEntry("placeholder", "ghost").containsEntry("locale", "pl");
        assertThat(ex.getParams().get("placeholders")).isEqualTo(List.of("ghost", "phantom"));
    }

    @Test
    @DisplayName("a null body and an unknown id are rejected cleanly")
    void nullRequestAndUnknownId() {
        assertThat(rejected(null).getMessageCode()).isEqualTo(MessageTemplateAdminService.ERR_BLANK);
        assertThatThrownBy(() -> service.update(404L, new UpdateRequest("a", "b", null)))
                .isInstanceOfSatisfying(ForemenApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(ex.getMessageCode()).isEqualTo(MessageTemplateAdminService.ERR_NOT_FOUND);
                });
    }

    @Test
    @DisplayName("a rejected update leaves the cached text untouched (R17.3)")
    void rejectedUpdateKeepsCache() {
        assertThat(templates.render("notification.test.k", Locale.ENGLISH, java.util.Map.of("project", "P")))
                .isEqualTo("Старый P");

        rejected(new UpdateRequest("{{ghost}}", "ok", null));

        assertThat(entity.getTextRu()).isEqualTo("Старый {{project}}");
        assertThat(templates.render("notification.test.k", Locale.ENGLISH, java.util.Map.of("project", "P")))
                .isEqualTo("Старый P");
    }

    // ----------------------------------------------------------------- update

    @Test
    @DisplayName("update: saves, evicts the cache so the next render uses the new text, publishes the event (R16.4)")
    void updateEvictsCacheAndPublishes() {
        java.util.Map<String, Object> params = java.util.Map.of("project", "P");
        assertThat(templates.render("notification.test.k", Locale.ENGLISH, params)).isEqualTo("Старый P");

        MessageTemplateView view = service.update(5L, new UpdateRequest("Новый {{project}}", "Nowy {{project}}", null));

        assertThat(view.textRu()).isEqualTo("Новый {{project}}");
        assertThat(templates.render("notification.test.k", Locale.ENGLISH, params)).isEqualTo("Новый P");
        assertThat(templates.render("notification.test.k", Locale.forLanguageTag("pl"), params)).isEqualTo("Nowy P");
        ArgumentCaptor<Object> event = ArgumentCaptor.forClass(Object.class);
        verify(events).publishEvent(event.capture());
        assertThat(event.getValue()).isEqualTo(new MessageTemplateUpdatedEvent(5L, "notification.test.k", true));
    }

    @Test
    @DisplayName("update: key and allowed params are never changed")
    void keyAndAllowedParamsImmutable() {
        service.update(5L, new UpdateRequest("Новый {{project}}", "Nowy {{project}}", null));

        assertThat(entity.getKey()).isEqualTo("notification.test.k");
        assertThat(entity.getAllowedParams()).containsExactly("project");
    }

    @Test
    @DisplayName("update: the sync switch alone is saved and flagged as not a text change")
    void syncSwitchOnly() {
        MessageTemplateView view = service.update(5L, new UpdateRequest(entity.getTextRu(), entity.getTextPl(), false));

        assertThat(view.whatsappSync()).isFalse();
        assertThat(entity.isWhatsappSync()).isFalse();
        ArgumentCaptor<Object> event = ArgumentCaptor.forClass(Object.class);
        verify(events).publishEvent(event.capture());
        assertThat(event.getValue()).isEqualTo(new MessageTemplateUpdatedEvent(5L, "notification.test.k", false));
    }

    @Test
    @DisplayName("update: identical texts are a no-op (no save, no event, no eviction)")
    void noOpUpdate() {
        service.update(5L, new UpdateRequest(entity.getTextRu(), entity.getTextPl(), null));

        verify(dao, never()).save(any());
        verify(events, never()).publishEvent(any(Object.class));
    }

    // ------------------------------------------------------------- list / status

    @Test
    @DisplayName("list: WhatsApp status per locale is NONE, the latest version's status, or OUTDATED after an edit (R17.1)")
    @SuppressWarnings("unchecked")
    void listStatuses() {
        LocalDateTime submitted = LocalDateTime.of(2026, 1, 1, 10, 0);
        entity.setUpdatedDate(submitted);
        MessageTemplateWhatsAppEntity ruV1 = row("ru", 1, WhatsAppTemplateStatus.REJECTED, submitted);
        MessageTemplateWhatsAppEntity ruV2 = row("ru", 2, WhatsAppTemplateStatus.APPROVED, submitted);
        when(whatsAppDao.findByTemplateId(5L)).thenReturn(List.of(ruV1, ruV2));
        when(dao.findAll(any(Specification.class), any(org.springframework.data.domain.Pageable.class)))
                .thenAnswer(inv -> new PageImpl<>(List.of(entity), inv.getArgument(1), 1));

        Page<MessageTemplateView> page = service.list(PageRequest.of(0, 20), null);
        MessageTemplateView v = page.getContent().get(0);
        assertThat(v.whatsappStatusRu()).as("latest version wins").isEqualTo("APPROVED");
        assertThat(v.whatsappStatusPl()).isEqualTo(MessageTemplateAdminService.STATUS_NONE);
        assertThat(v.allowedParams()).containsExactly("project");

        entity.setUpdatedDate(submitted.plusMinutes(5));
        assertThat(service.list(PageRequest.of(0, 20), "q").getContent().get(0).whatsappStatusRu())
                .isEqualTo(MessageTemplateAdminService.STATUS_OUTDATED);
    }

    private MessageTemplateWhatsAppEntity row(String locale, int version, WhatsAppTemplateStatus status,
                                              LocalDateTime submittedAt) {
        MessageTemplateWhatsAppEntity r = new MessageTemplateWhatsAppEntity();
        r.setTemplate(entity);
        r.setLocale(locale);
        r.setVersion(version);
        r.setStatus(status);
        r.setSubmittedAt(submittedAt);
        return r;
    }
}
