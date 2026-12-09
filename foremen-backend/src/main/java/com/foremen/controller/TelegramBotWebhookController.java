package com.foremen.controller;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.foremen.service.notification.channel.NotificationChannelsProperties;
import com.foremen.service.notification.channel.TelegramUpdateHandler;

import lombok.RequiredArgsConstructor;

/**
 * FOR-05-07c (Requirements 12.1-12.3, 12.7, 13.4): Telegram notification bot webhook. Carries none of
 * the permission annotations ({@code permitAll}); authenticity is the constant-time check of the
 * {@code X-Telegram-Bot-Api-Secret-Token} header. Missing or wrong secret answers 401, an unconfigured
 * secret answers 403, and an authenticated request always answers 200 so Telegram does not retry.
 */
@RestController
@RequestMapping("/api/public/telegram")
@RequiredArgsConstructor
public class TelegramBotWebhookController {

    private static final Logger log = LoggerFactory.getLogger(TelegramBotWebhookController.class);

    private final NotificationChannelsProperties properties;
    private final TelegramUpdateHandler handler;

    @PostMapping("/webhook")
    public ResponseEntity<Void> webhook(
            @RequestHeader(value = "X-Telegram-Bot-Api-Secret-Token", required = false) String secretHeader,
            @RequestBody(required = false) String body) {
        String expected = properties.telegram().webhookSecret();
        if (expected == null || expected.isBlank()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        if (secretHeader == null || !MessageDigest.isEqual(
                secretHeader.getBytes(StandardCharsets.UTF_8), expected.getBytes(StandardCharsets.UTF_8))) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        try {
            handler.handle(body);
        } catch (RuntimeException ex) {
            log.warn("telegram webhook processing failed: {}", ex.getClass().getSimpleName());
        }
        return ResponseEntity.ok().build();
    }
}
