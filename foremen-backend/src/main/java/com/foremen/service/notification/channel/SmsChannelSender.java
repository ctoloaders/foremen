package com.foremen.service.notification.channel;

import org.springframework.stereotype.Component;

import com.foremen.dao.model.NotificationChannel;
import com.foremen.dao.model.UserEntity;
import com.twilio.exception.ApiException;
import com.twilio.rest.api.v2010.account.Message;
import com.twilio.rest.api.v2010.account.MessageCreator;
import com.twilio.type.PhoneNumber;

/**
 * FOR-05-07c (Requirements 9.5, 9.6): sends the SMS through the Twilio Messages API to the E.164
 * phone of the user profile, using {@code messaging-service-sid} when set, otherwise {@code sms-from}.
 * The text is limited to 320 characters by {@link ChannelMessageComposer#smsText}.
 */
@Component
public class SmsChannelSender implements NotificationChannelSender {

    private final NotificationChannelsProperties properties;
    private final TwilioClientFactory clients;
    private final ChannelMessageComposer composer;

    public SmsChannelSender(NotificationChannelsProperties properties, TwilioClientFactory clients,
                            ChannelMessageComposer composer) {
        this.properties = properties;
        this.clients = clients;
        this.composer = composer;
    }

    @Override
    public NotificationChannel channel() {
        return NotificationChannel.SMS;
    }

    @Override
    public boolean isConfigured() {
        return properties.twilio().smsConfigured();
    }

    @Override
    public SendResult send(UserEntity recipient, ChannelAddress address, RenderedMessage message) {
        String phone = recipient.getPhone();
        if (phone == null || phone.isBlank()) {
            return SendResult.failed("recipient has no phone number");
        }
        NotificationChannelsProperties.Twilio twilio = properties.twilio();
        String text = composer.smsText(message.composed());
        try {
            PhoneNumber to = new PhoneNumber(phone.trim());
            MessageCreator creator = twilio.messagingServiceSid().isBlank()
                    ? Message.creator(to, new PhoneNumber(twilio.smsFrom()), text)
                    : Message.creator(to, twilio.messagingServiceSid(), text);
            String callback = twilio.statusCallbackUrl();
            if (callback != null && !callback.isBlank()) {
                creator.setStatusCallback(java.net.URI.create(callback.trim()));
            }
            Message sent = creator.create(clients.client());
            return SendResult.ok(sent == null ? null : sent.getSid(), text);
        } catch (ApiException ex) {
            return SendResult.failed(ProviderErrors.sanitize(
                    "Twilio" + (ex.getCode() == null ? "" : " " + ex.getCode()) + ": " + ex.getMessage(),
                    twilio.authToken(), twilio.accountSid()));
        } catch (Exception ex) {
            return SendResult.failed(ProviderErrors.describe(ex, twilio.authToken(), twilio.accountSid()));
        }
    }
}
