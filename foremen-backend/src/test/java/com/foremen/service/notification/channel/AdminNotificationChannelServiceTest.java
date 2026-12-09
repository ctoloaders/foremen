package com.foremen.service.notification.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import com.foremen.dao.UserDao;
import com.foremen.dao.UserNotificationChannelDao;
import com.foremen.dao.model.NotificationChannel;
import com.foremen.dao.model.RoleEntity;
import com.foremen.dao.model.UserEntity;
import com.foremen.dao.model.UserNotificationChannelEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.audit.AuditLogDao;

/**
 * FOR-05-07c task 12.4: the SMS provider-off branches of {@link AdminNotificationChannelService}
 * (409 on enable, disable still allowed). Real collaborators are mocked only at the DAO / provider-flag edge.
 *
 * <p><b>Validates: Requirements 21.5, 21.6</b>
 */
class AdminNotificationChannelServiceTest {

    private UserDao userDao;
    private UserNotificationChannelDao channelDao;
    private ChannelPreferenceService preferenceService;
    private AdminNotificationChannelService service;
    private UserEntity user;

    @BeforeEach
    void setUp() {
        userDao = mock(UserDao.class);
        channelDao = mock(UserNotificationChannelDao.class);
        preferenceService = mock(ChannelPreferenceService.class);
        service = new AdminNotificationChannelService(userDao, channelDao, preferenceService,
                new ChannelPolicy(), mock(AuditLogDao.class));
        RoleEntity role = new RoleEntity();
        role.setCode("MANAGER");
        user = new UserEntity();
        user.setId(5L);
        user.setRole(role);
        user.setPhone("+48123456789");
        when(userDao.findById(5L)).thenReturn(Optional.of(user));
        when(channelDao.findByUserIdAndChannel(5L, NotificationChannel.SMS)).thenReturn(Optional.empty());
        when(channelDao.save(any(UserNotificationChannelEntity.class))).thenAnswer(i -> i.getArgument(0));
        when(preferenceService.isProviderConfigured(NotificationChannel.SMS)).thenReturn(false);
    }

    @Test
    @DisplayName("enabling SMS while the provider is off is 409 unavailable")
    void enableWithProviderOffIs409() {
        assertThatThrownBy(() -> service.setEnabled(1L, 5L, NotificationChannel.SMS, true))
                .isInstanceOfSatisfying(ForemenApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    @DisplayName("disabling SMS while the provider is off succeeds and reports PROVIDER_OFF")
    void disableWithProviderOffSucceeds() {
        var cell = service.setEnabled(1L, 5L, NotificationChannel.SMS, false);
        assertThat(cell.enabled()).isFalse();
        assertThat(cell.available()).isFalse();
        assertThat(cell.unavailableReason()).isEqualTo(AdminNotificationChannelService.REASON_PROVIDER_OFF);
    }
}
