package com.foremen.service.offer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

import com.foremen.dao.NotificationDao;
import com.foremen.dao.UserDao;
import com.foremen.dao.model.NotificationEntity;
import com.foremen.dao.model.UserEntity;
import com.foremen.service.messagetemplate.MessageTemplateService;
import com.foremen.service.notification.channel.NotificationCreatedEvent;

import jakarta.persistence.EntityManager;

/**
 * FOR-05-07c task 6.1: {@link NotificationService#create} publishes the fan-out event after saving and never
 * fails because of it (publisher failure, including a failing executor submission surfacing as an exception).
 *
 * <p><b>Validates: Requirements 7.1, 7.4</b>
 */
class NotificationServiceFanOutPublishTest {

    private final UserDao userDao = mock(UserDao.class);
    private final NotificationDao notificationDao = mock(NotificationDao.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final MessageTemplateService templates = mock(MessageTemplateService.class);
    private final NotificationService service =
            new NotificationService(notificationDao, userDao, mock(EntityManager.class), templates, events);

    private void stubSave() {
        UserEntity u = new UserEntity();
        u.setId(9L);
        u.setLocale(Locale.forLanguageTag("ru"));
        when(userDao.findById(9L)).thenReturn(Optional.of(u));
        when(templates.renderSafe(any(), any(), any())).thenReturn("Title");
        when(notificationDao.save(any())).thenAnswer(inv -> {
            NotificationEntity n = inv.getArgument(0);
            n.setId(123L);
            return n;
        });
    }

    @Test
    @DisplayName("create publishes NotificationCreatedEvent with the saved id and recipient")
    void publishesEvent() {
        stubSave();
        NotificationEntity saved = service.create(9L, "notification.x", Map.of("a", "b"), "body", "/link");
        ArgumentCaptor<Object> cap = ArgumentCaptor.forClass(Object.class);
        verify(events).publishEvent(cap.capture());
        assertThat(cap.getValue()).isEqualTo(new NotificationCreatedEvent(123L, 9L));
        assertThat(saved.getId()).isEqualTo(123L);
    }

    @Test
    @DisplayName("create returns the saved notification when publishing throws (R7.4)")
    void publishFailureDoesNotBreakCreate() {
        stubSave();
        doThrow(new IllegalStateException("publish failed")).when(events).publishEvent(any(Object.class));
        assertThatCode(() -> {
            NotificationEntity saved = service.create(9L, "notification.x", null, "body", null);
            assertThat(saved.getId()).isEqualTo(123L);
            assertThat(saved.getTitle()).isEqualTo("Title");
        }).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("create returns the saved notification when the executor rejects the task (RejectedExecutionException)")
    void executorRejectionDoesNotBreakCreate() {
        stubSave();
        doThrow(new java.util.concurrent.RejectedExecutionException("queue full"))
                .when(events).publishEvent(any(Object.class));
        assertThatCode(() -> service.create(9L, "notification.x", null, null, null)).doesNotThrowAnyException();
    }
}
