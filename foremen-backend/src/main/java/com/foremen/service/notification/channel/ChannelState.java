package com.foremen.service.notification.channel;

import com.foremen.dao.model.NotificationChannel;

/**
 * FOR-05-07c (Requirement 2.5): one external channel as returned by {@code GET /api/notification-channels}.
 * {@code maskedAddress} never contains a full address; a Telegram chat id is reported only as
 * {@code linked = true} (Requirement 13.3).
 */
public record ChannelState(
        NotificationChannel channel,
        boolean enabled,
        boolean linked,
        String maskedAddress,
        boolean available,
        boolean linkable) {
}
