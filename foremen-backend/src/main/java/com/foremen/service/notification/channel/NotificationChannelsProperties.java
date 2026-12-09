package com.foremen.service.notification.channel;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * FOR-05-07c: external notification channel configuration, bound from {@code foremen.notifications}.
 *
 * <p>Every secret comes from the environment; blank values mean "provider not configured" and the
 * matching sender reports {@code isConfigured() == false}. The {@code toString} of the nested
 * credential records is overridden so tokens never reach logs.
 */
@ConfigurationProperties(prefix = "foremen.notifications")
public record NotificationChannelsProperties(
        @DefaultValue("http://localhost:3000") String publicBaseUrl,
        @DefaultValue Telegram telegram,
        @DefaultValue Twilio twilio,
        @DefaultValue Executor executor) {

    /** Telegram bot credentials and webhook settings (the backend bot sends, receives updates and links chats). */
    public record Telegram(
            @DefaultValue("") String botToken,
            @DefaultValue("") String botUsername,
            @DefaultValue("") String webhookSecret,
            @DefaultValue("") String webhookUrl) {

        public boolean configured() {
            return !botToken.isBlank();
        }

        /** True when the webhook can be registered and incoming updates accepted. */
        public boolean webhookConfigured() {
            return configured() && !webhookSecret.isBlank() && !webhookUrl.isBlank();
        }

        @Override
        public String toString() {
            return "Telegram[botUsername=" + botUsername + "]";
        }
    }

    /** Twilio credentials, senders and the WhatsApp template sync switch. */
    public record Twilio(
            @DefaultValue("") String accountSid,
            @DefaultValue("") String authToken,
            @DefaultValue("") String smsFrom,
            @DefaultValue("") String messagingServiceSid,
            @DefaultValue("") String whatsappFrom,
            @DefaultValue("") String whatsappContentSid,
            @DefaultValue("") String webhookUrl,
            @DefaultValue("") String statusCallbackUrl,
            @DefaultValue TemplateSync templateSync) {

        public boolean credentialsPresent() {
            return !accountSid.isBlank() && !authToken.isBlank();
        }

        public boolean smsConfigured() {
            return credentialsPresent() && (!messagingServiceSid.isBlank() || !smsFrom.isBlank());
        }

        public boolean whatsappConfigured() {
            return credentialsPresent() && !whatsappFrom.isBlank();
        }

        @Override
        public String toString() {
            return "Twilio[accountSid=" + (accountSid.isBlank() ? "" : "***") + "]";
        }
    }

    /** WhatsApp template sync scheduler settings (Requirement 18.6). */
    public record TemplateSync(
            @DefaultValue("false") boolean enabled,
            @DefaultValue("PT15M") Duration interval) {
    }

    /** Bounded fan-out executor (Requirement 7.7). */
    public record Executor(
            @DefaultValue("2") int core,
            @DefaultValue("8") int max,
            @DefaultValue("500") int queue) {
    }
}
