package com.foremen.controller;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.foremen.dao.model.ProviderDeliveryStatus;
import com.foremen.service.notification.channel.DeliveryStatusService;
import com.foremen.service.notification.channel.NotificationChannelsProperties;
import com.twilio.security.RequestValidator;

/**
 * FOR-05-07c (Requirements 20.6, 20.7, 20.10-20.12): Twilio message status callback. Carries none of
 * the permission annotations ({@code permitAll}); authenticity is the {@code X-Twilio-Signature} check
 * against the configured status-callback URL. Missing configuration or an invalid signature answers 403.
 * Every authenticated request answers 200 with an empty body. Addresses and message bodies are never logged.
 */
@RestController
@RequestMapping("/api/public/twilio")
public class TwilioStatusCallbackController {

    private static final Logger log = LoggerFactory.getLogger(TwilioStatusCallbackController.class);

    private final DeliveryStatusService deliveryStatusService;
    private final NotificationChannelsProperties properties;

    public TwilioStatusCallbackController(DeliveryStatusService deliveryStatusService,
            NotificationChannelsProperties properties) {
        this.deliveryStatusService = deliveryStatusService;
        this.properties = properties;
    }

    @PostMapping("/status")
    public ResponseEntity<Void> status(
            @RequestHeader(value = "X-Twilio-Signature", required = false) String signature,
            @RequestParam Map<String, String> params) {
        if (!signatureValid(signature, params)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        try {
            Optional<ProviderDeliveryStatus> mapped =
                    DeliveryStatusService.fromTwilioStatus(params.get("MessageStatus"));
            String sid = params.get("MessageSid");
            if (mapped.isPresent() && sid != null && !sid.isBlank()) {
                deliveryStatusService.apply(sid, mapped.get(), OffsetDateTime.now(), errorText(params));
            }
        } catch (RuntimeException ex) {
            log.warn("Twilio status callback processing failed: {}", ex.getClass().getSimpleName());
        }
        return ResponseEntity.ok().build();
    }

    private static String errorText(Map<String, String> params) {
        String code = params.get("ErrorCode");
        String message = params.get("ErrorMessage");
        boolean hasCode = code != null && !code.isBlank();
        boolean hasMessage = message != null && !message.isBlank();
        if (hasCode && hasMessage) {
            return code + ": " + message;
        }
        if (hasCode) {
            return code;
        }
        return hasMessage ? message : null;
    }

    private boolean signatureValid(String signature, Map<String, String> params) {
        NotificationChannelsProperties.Twilio twilio = properties.twilio();
        if (signature == null || signature.isBlank() || twilio.authToken().isBlank()
                || twilio.statusCallbackUrl().isBlank()) {
            return false;
        }
        try {
            return new RequestValidator(twilio.authToken()).validate(twilio.statusCallbackUrl(), params, signature);
        } catch (RuntimeException ex) {
            return false;
        }
    }
}
