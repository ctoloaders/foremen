package com.foremen.service.notification.channel;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * FOR-05-07c (Requirement 12.6): registers the Telegram webhook on application start. Telegram's
 * {@code setWebhook} is idempotent, so repeated registration is safe. The registrar never throws and
 * never stops startup; a failure is logged as WARN. Secrets and the bot token are never logged.
 */
@Component
public class TelegramWebhookRegistrar {

    private static final Logger log = LoggerFactory.getLogger(TelegramWebhookRegistrar.class);

    private final NotificationChannelsProperties properties;
    private final TelegramBotClient botClient;

    public TelegramWebhookRegistrar(NotificationChannelsProperties properties, TelegramBotClient botClient) {
        this.properties = properties;
        this.botClient = botClient;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        register();
    }

    /** Registers the webhook when fully configured; returns true when Telegram accepted it. */
    public boolean register() {
        try {
            NotificationChannelsProperties.Telegram telegram = properties.telegram();
            if (!telegram.webhookConfigured()) {
                log.info("Telegram webhook registration skipped: bot token, webhook URL or webhook secret is not set");
                return false;
            }
            SendResult result = botClient.setWebhook(telegram.webhookUrl(), telegram.webhookSecret());
            if (result.success()) {
                log.info("Telegram webhook registered for {}", telegram.webhookUrl());
                return true;
            }
            log.warn("Telegram webhook registration failed: {}", result.errorMessage());
            return false;
        } catch (Exception ex) {
            log.warn("Telegram webhook registration failed: {}", ex.getClass().getSimpleName());
            return false;
        }
    }
}
