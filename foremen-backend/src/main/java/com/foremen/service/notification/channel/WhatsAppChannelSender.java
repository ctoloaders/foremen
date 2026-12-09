package com.foremen.service.notification.channel;

import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.foremen.dao.model.NotificationChannel;
import com.foremen.dao.model.UserEntity;
import com.foremen.service.messagetemplate.WhatsAppTemplateSyncService;
import com.foremen.service.messagetemplate.WhatsAppTemplateSyncService.ActiveVersion;
import com.twilio.exception.ApiException;
import com.twilio.rest.api.v2010.account.Message;
import com.twilio.rest.api.v2010.account.MessageCreator;
import com.twilio.type.PhoneNumber;

import lombok.extern.slf4j.Slf4j;

/**
 * FOR-05-07c (Requirements 9.4, 9.6): sends through the Twilio Messages API with
 * {@code From=whatsapp:<number>} and {@code To=<stored address>}. When the template module has an
 * active approved version for (type, locale), the message goes out with {@code ContentSid} and
 * {@code ContentVariables} (valid outside the 24-hour window). Otherwise it is free-form text, and a
 * Twilio window error is returned as a failure (no retry).
 */
@Slf4j
@Component
public class WhatsAppChannelSender implements NotificationChannelSender {

    private final NotificationChannelsProperties properties;
    private final TwilioClientFactory clients;
    private final WhatsAppTemplateSyncService templateSync;
    private final ObjectMapper objectMapper;

    public WhatsAppChannelSender(NotificationChannelsProperties properties, TwilioClientFactory clients,
                                 WhatsAppTemplateSyncService templateSync) {
        ObjectMapper objectMapper = new ObjectMapper();
        this.properties = properties;
        this.clients = clients;
        this.templateSync = templateSync;
        this.objectMapper = objectMapper;
    }

    @Override
    public NotificationChannel channel() {
        return NotificationChannel.WHATSAPP;
    }

    @Override
    public boolean isConfigured() {
        return properties.twilio().whatsappConfigured();
    }

    @Override
    public SendResult send(UserEntity recipient, ChannelAddress address, RenderedMessage message) {
        if (address == null || address.value() == null || address.value().isBlank()) {
            return SendResult.failed("channel is not linked");
        }
        NotificationChannelsProperties.Twilio twilio = properties.twilio();
        try {
            PhoneNumber to = new PhoneNumber(address.value());
            PhoneNumber from = new PhoneNumber(fromAddress(twilio.whatsappFrom()));

            Optional<ActiveVersion> active = activeVersion(message);
            MessageCreator creator;
            if (active.isPresent()) {
                Map<String, String> variables = templateSync.buildContentVariables(
                        active.get(), message.params(), message.composed().body(), message.composed().link());
                creator = Message.creator(to, from, (String) null)
                        .setContentSid(active.get().contentSid())
                        .setContentVariables(objectMapper.writeValueAsString(variables));
            } else {
                creator = Message.creator(to, from, message.composed().text());
            }
            String callback = twilio.statusCallbackUrl();
            if (callback != null && !callback.isBlank()) {
                creator.setStatusCallback(java.net.URI.create(callback.trim()));
            }
            Message sent = creator.create(clients.client());
            return sent == null || sent.getSid() == null ? SendResult.ok() : SendResult.ok(sent.getSid());
        } catch (ApiException ex) {
            return SendResult.failed(ProviderErrors.sanitize(
                    "Twilio" + (ex.getCode() == null ? "" : " " + ex.getCode()) + ": " + ex.getMessage(),
                    twilio.authToken(), twilio.accountSid()));
        } catch (JsonProcessingException ex) {
            return SendResult.failed("could not build template variables");
        } catch (Exception ex) {
            return SendResult.failed(ProviderErrors.describe(ex, twilio.authToken(), twilio.accountSid()));
        }
    }

    /** A failing template lookup must not block the free-form fallback. */
    private Optional<ActiveVersion> activeVersion(RenderedMessage message) {
        try {
            return templateSync.activeVersion(message.type(), message.locale().getLanguage());
        } catch (RuntimeException ex) {
            log.warn("WhatsApp active template lookup failed type={}: {}", message.type(), ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    static String fromAddress(String configured) {
        String value = configured.trim();
        return value.startsWith("whatsapp:") ? value : "whatsapp:" + value;
    }
}
