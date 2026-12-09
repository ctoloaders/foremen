package com.foremen.service.notification.channel;

import com.foremen.dao.model.NotificationChannel;
import com.foremen.dao.model.UserEntity;

/**
 * FOR-05-07c (Requirement 9.1): one implementation per external channel. {@code send} never has to
 * throw: provider failures are returned as {@link SendResult#failed(String)} with a credential-free
 * message; the fan-out additionally guards against unexpected exceptions.
 */
public interface NotificationChannelSender {

    NotificationChannel channel();

    /** False when the provider credentials are absent; the fan-out then skips the channel silently (R9.7). */
    boolean isConfigured();

    SendResult send(UserEntity recipient, ChannelAddress address, RenderedMessage message);
}
