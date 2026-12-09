package com.foremen.controller;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.foremen.dao.model.ProviderDeliveryStatus;
import com.foremen.service.notification.channel.DeliveryStatusService;
import com.foremen.service.notification.channel.SendGridEventSignatureVerifier;

/**
 * FOR-05-07c (Requirements 20.5, 20.11, 20.12): SendGrid signed event webhook. Carries none of the
 * permission annotations ({@code permitAll}); authenticity is the ECDSA signature check. A request that
 * fails verification answers 403; an authenticated one always answers 200, even when single events fail.
 * Bodies and addresses are never logged.
 */
@RestController
@RequestMapping("/api/public/sendgrid")
public class SendGridEventWebhookController {

    private static final Logger log = LoggerFactory.getLogger(SendGridEventWebhookController.class);

    static final String SIGNATURE_HEADER = "X-Twilio-Email-Event-Webhook-Signature";
    static final String TIMESTAMP_HEADER = "X-Twilio-Email-Event-Webhook-Timestamp";

    private final SendGridEventSignatureVerifier verifier;
    private final DeliveryStatusService deliveryStatusService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public SendGridEventWebhookController(SendGridEventSignatureVerifier verifier,
            DeliveryStatusService deliveryStatusService) {
        this.verifier = verifier;
        this.deliveryStatusService = deliveryStatusService;
    }

    @PostMapping("/events")
    public ResponseEntity<Void> events(
            @RequestHeader(value = SIGNATURE_HEADER, required = false) String signature,
            @RequestHeader(value = TIMESTAMP_HEADER, required = false) String timestamp,
            @RequestBody(required = false) byte[] body) {
        if (body == null || !verifier.verify(signature, timestamp, body)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(body);
        } catch (Exception ex) {
            log.warn("SendGrid event webhook: unparseable payload");
            return ResponseEntity.ok().build();
        }
        if (root != null && root.isArray()) {
            for (JsonNode event : root) {
                try {
                    handle(event);
                } catch (RuntimeException ex) {
                    log.warn("SendGrid event webhook: event failed");
                }
            }
        }
        return ResponseEntity.ok().build();
    }

    private void handle(JsonNode event) {
        if (event == null || !event.isObject()) {
            return;
        }
        Optional<ProviderDeliveryStatus> status = DeliveryStatusService.fromSendGridEvent(text(event, "event"));
        if (status.isEmpty()) {
            return;
        }
        String ref = text(event, "foremen_ref");
        if (ref == null || ref.isBlank()) {
            return;
        }
        JsonNode ts = event.get("timestamp");
        OffsetDateTime at = ts != null && ts.canConvertToLong()
                ? OffsetDateTime.ofInstant(Instant.ofEpochSecond(ts.asLong()), ZoneOffset.UTC)
                : null;
        String error = text(event, "reason");
        if (error == null || error.isBlank()) {
            error = text(event, "response");
        }
        deliveryStatusService.apply(ref, status.get(), at, error);
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() || !v.isValueNode() ? null : v.asText();
    }
}
