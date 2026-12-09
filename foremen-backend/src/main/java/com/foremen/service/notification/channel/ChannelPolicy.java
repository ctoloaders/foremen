package com.foremen.service.notification.channel;

import java.util.Set;

import org.springframework.stereotype.Component;

import com.foremen.dao.model.NotificationChannel;

/**
 * FOR-05-07c (Requirement 4.1, 4.4): the single place that decides which roles may use a channel.
 * SMS is limited to {@code CLIENT} and {@code MANAGER}; every other channel is open to all roles.
 * Used by the preference service, the channel listing and the fan-out.
 */
@Component
public class ChannelPolicy {

    private static final Set<String> SMS_ROLES = Set.of("CLIENT", "MANAGER");

    public boolean isAllowedForRole(NotificationChannel channel, String roleCode) {
        if (channel == NotificationChannel.SMS) {
            return roleCode != null && SMS_ROLES.contains(roleCode);
        }
        return true;
    }
}
