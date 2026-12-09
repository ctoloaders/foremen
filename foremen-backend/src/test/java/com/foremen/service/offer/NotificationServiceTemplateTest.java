package com.foremen.service.offer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.HttpStatus;

import com.foremen.dao.MessageTemplateDao;
import com.foremen.dao.NotificationDao;
import com.foremen.dao.UserDao;
import com.foremen.dao.model.MessageTemplateEntity;
import com.foremen.dao.model.NotificationEntity;
import com.foremen.dao.model.UserEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.messagetemplate.MessageTemplateService;

import jakarta.persistence.EntityManager;

/**
 * FOR-05-07c task 6.4: {@link NotificationService#create} renders the title once, in the <b>recipient's</b>
 * locale (not the caller's), stores the raw {@code params}, falls back to the generic text and keeps the
 * legacy 4-argument overload working.
 *
 * <p><b>Validates: Requirements 8.1, 8.9, 8.10, 16.6</b>
 */
class NotificationServiceTemplateTest {

    private static final String TYPE = "notification.test.estimateApproved";

    private UserDao userDao;
    private NotificationDao notificationDao;
    private MessageTemplateDao templateDao;
    private NotificationService service;

    @BeforeEach
    void setUp() {
        userDao = mock(UserDao.class);
        notificationDao = mock(NotificationDao.class);
        templateDao = mock(MessageTemplateDao.class);
        when(notificationDao.save(any())).thenAnswer(inv -> inv.getArgument(0));
        service = new NotificationService(notificationDao, userDao, mock(EntityManager.class),
                new MessageTemplateService(templateDao),
                mock(org.springframework.context.ApplicationEventPublisher.class));

        MessageTemplateEntity t = new MessageTemplateEntity();
        t.setKey(TYPE);
        t.setTextRu("Смета {{project}} утверждена");
        t.setTextPl("Wycena {{project}} zatwierdzona");
        when(templateDao.findByKey(TYPE)).thenReturn(Optional.of(t));
        MessageTemplateEntity generic = new MessageTemplateEntity();
        generic.setKey(MessageTemplateService.GENERIC_KEY);
        generic.setTextRu("Новое уведомление");
        generic.setTextPl("Nowe powiadomienie");
        when(templateDao.findByKey(MessageTemplateService.GENERIC_KEY)).thenReturn(Optional.of(generic));
    }

    @AfterEach
    void resetLocale() {
        LocaleContextHolder.resetLocaleContext();
    }

    private UserEntity user(long id, String languageTag) {
        UserEntity u = new UserEntity();
        u.setId(id);
        u.setLocale(Locale.forLanguageTag(languageTag));
        when(userDao.findById(id)).thenReturn(Optional.of(u));
        return u;
    }

    @Test
    @DisplayName("the title is rendered in the recipient's locale, whatever the caller's locale is (R8.9)")
    void titleUsesRecipientLocaleNotCallers() {
        user(1L, "pl");
        user(2L, "ru");
        Map<String, Object> params = Map.of("project", "Dom");

        LocaleContextHolder.setLocale(Locale.forLanguageTag("ru"));
        NotificationEntity forPolishRecipient = service.create(1L, TYPE, params, null, "/x");
        LocaleContextHolder.setLocale(Locale.forLanguageTag("pl"));
        NotificationEntity forRussianRecipient = service.create(2L, TYPE, params, null, "/x");

        assertThat(forPolishRecipient.getTitle()).isEqualTo("Wycena Dom zatwierdzona");
        assertThat(forRussianRecipient.getTitle()).isEqualTo("Смета Dom утверждена");
    }

    @Test
    @DisplayName("the raw params are stored beside the rendered title; empty params are stored as null (R16.6)")
    void storesParams() {
        user(1L, "ru");

        NotificationEntity withParams = service.create(1L, TYPE, Map.of("project", "Dom"), "body", "/link");
        NotificationEntity noParams = service.create(1L, TYPE, Map.of(), null, null);
        NotificationEntity nullParams = service.create(1L, TYPE, null, null, null);

        assertThat(withParams.getParams()).containsExactly(Map.entry("project", "Dom"));
        assertThat(withParams.getBody()).isEqualTo("body");
        assertThat(withParams.getDeepLink()).isEqualTo("/link");
        assertThat(withParams.isRead()).isFalse();
        assertThat(noParams.getParams()).isNull();
        assertThat(nullParams.getParams()).isNull();
    }

    @Test
    @DisplayName("a type without a template stores the generic text and still creates the notification (R8.3)")
    void unknownTypeFallsBackToGeneric() {
        user(1L, "pl");
        when(templateDao.findByKey("notification.team.workerTypeChanged")).thenReturn(Optional.empty());

        NotificationEntity n = service.create(1L, "notification.team.workerTypeChanged", Map.of("a", "b"), null, null);

        assertThat(n.getType()).isEqualTo("notification.team.workerTypeChanged");
        assertThat(n.getTitle()).isEqualTo("Nowe powiadomienie");
    }

    @Test
    @DisplayName("a template lookup failure never prevents the notification (R8.3)")
    void renderFailureDoesNotBlockCreation() {
        user(1L, "ru");
        when(templateDao.findByKey(TYPE)).thenThrow(new IllegalStateException("db"));
        when(templateDao.findByKey(MessageTemplateService.GENERIC_KEY)).thenThrow(new IllegalStateException("db"));

        NotificationEntity n = service.create(1L, TYPE, Map.of(), null, null);

        assertThat(n.getTitle()).isNotBlank();
    }

    @Test
    @DisplayName("the legacy 4-argument overload delegates with params = null and still stores a title")
    void legacyOverloadDelegates() {
        user(1L, "pl");
        when(templateDao.findByKey("notification.legacy")).thenReturn(Optional.empty());

        NotificationEntity n = service.create(1L, "notification.legacy", "body", "/l");

        assertThat(n.getParams()).isNull();
        assertThat(n.getBody()).isEqualTo("body");
        assertThat(n.getTitle()).isEqualTo("Nowe powiadomienie");
    }

    @Test
    @DisplayName("an unknown recipient is 404 for both overloads")
    void unknownRecipient() {
        when(userDao.findById(anyLong())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(99L, TYPE, Map.of(), null, null))
                .isInstanceOfSatisfying(ForemenApiException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> service.create(99L, TYPE, null, null))
                .isInstanceOf(ForemenApiException.class);
    }
}
