package com.foremen.service.notification.channel;

import org.springframework.stereotype.Component;

import com.foremen.dao.model.NotificationChannel;
import com.foremen.dao.model.UserEntity;

/**
 * FOR-05-07c (Requirements 9.3, 9.6): sends the notification text to the stored {@code chat_id}
 * through {@link TelegramBotClient}, which owns the Bot API URL, the token, the timeouts and the
 * credential-safe error texts.
 */
@Component
public class TelegramChannelSender implements NotificationChannelSender {

    private final TelegramBotClient client;

    public TelegramChannelSender(TelegramBotClient client) {
        this.client = client;
    }

    @Override
    public NotificationChannel channel() {
        return NotificationChannel.TELEGRAM;
    }

    @Override
    public boolean isConfigured() {
        return client.isConfigured();
    }

    @Override
    public SendResult send(UserEntity recipient, ChannelAddress address, RenderedMessage message) {
        if (address == null || address.value() == null || address.value().isBlank()) {
            return SendResult.failed("channel is not linked");
        }
        return client.sendMessage(address.value(), message.composed().text());
    }
}
