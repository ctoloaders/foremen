package com.foremen.controller;

import java.util.Locale;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.foremen.config.i18n.MessageResolver;
import com.foremen.service.notification.channel.ChannelLinkService;
import com.foremen.service.notification.channel.ChannelLinkService.WhatsAppLinkResult;
import com.foremen.service.notification.channel.NotificationChannelsProperties;
import com.twilio.security.RequestValidator;

import lombok.RequiredArgsConstructor;

/**
 * FOR-05-07c (Requirements 6.3-6.6, 13.4): Twilio inbound WhatsApp webhook. Carries none of the
 * permission annotations ({@code permitAll}); authenticity is the {@code X-Twilio-Signature} check. An
 * invalid or unverifiable request answers 403 and touches no data.
 */
@RestController
@RequestMapping("/api/public/twilio")
@RequiredArgsConstructor
public class TwilioWhatsAppWebhookController {

    static final String LINKED = "notification.whatsapp.linked";
    static final String INVALID_CODE = "notification.whatsapp.invalidCode";
    static final String HELP = "notification.whatsapp.help";

    private static final Locale RU = Locale.of("ru");
    private static final Locale PL = Locale.of("pl");

    private final ChannelLinkService linkService;
    private final NotificationChannelsProperties properties;
    private final MessageResolver messages;

    @PostMapping(value = "/whatsapp", produces = MediaType.APPLICATION_XML_VALUE)
    public ResponseEntity<String> inbound(
            @RequestHeader(value = "X-Twilio-Signature", required = false) String signature,
            @RequestParam Map<String, String> params) {
        if (!signatureValid(signature, params)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        WhatsAppLinkResult result = linkService.consumeWhatsApp(params.get("Body"), params.get("From"));
        String text = switch (result.outcome()) {
            case LINKED -> messages.resolve(LINKED, null, result.locale());
            case INVALID_CODE -> bilingual(INVALID_CODE);
            case HELP -> bilingual(HELP);
        };
        return ResponseEntity.ok("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Response><Message>"
                + escapeXml(text) + "</Message></Response>");
    }

    private boolean signatureValid(String signature, Map<String, String> params) {
        NotificationChannelsProperties.Twilio twilio = properties.twilio();
        if (signature == null || signature.isBlank() || twilio.authToken().isBlank()
                || twilio.webhookUrl().isBlank()) {
            return false;
        }
        try {
            return new RequestValidator(twilio.authToken()).validate(twilio.webhookUrl(), params, signature);
        } catch (RuntimeException ex) {
            return false;
        }
    }

    /** The locale of an unknown sender is unknown: answer in Russian and Polish. */
    private String bilingual(String key) {
        return messages.resolve(key, null, RU) + "\n\n" + messages.resolve(key, null, PL);
    }

    private static String escapeXml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&apos;");
    }
}
