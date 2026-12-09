package com.foremen.service.notification.channel;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

import com.foremen.dao.model.NotificationChannel;
import com.foremen.dao.model.UserEntity;
import com.foremen.service.notification.channel.ChannelMessageComposer.ComposedMessage;

import jakarta.mail.internet.MimeMessage;

/**
 * FOR-05-07c (Requirement 9.2): sends the notification to the user e-mail, rendering the
 * mail/notification template. Transport is Twilio SendGrid (Mail Send v3) when
 * foremen.notifications.sendgrid.api-key and from are set, otherwise the Spring Mail SMTP setup.
 */
@Component
public class EmailChannelSender implements NotificationChannelSender {

    static final String TEMPLATE = "mail/notification";
    static final String SENDGRID_URL = "https://api.sendgrid.com/v3/mail/send";

    private final JavaMailSender mailSender;
    private final TemplateEngine templateEngine;
    private final String from;
    private final String mailHost;
    private final String sendGridApiKey;
    private final String sendGridFrom;
    private final String sendGridFromName;
    private final String sendGridUrl;
    private final RestClient restClient;

    public EmailChannelSender(JavaMailSender mailSender,
                              TemplateEngine templateEngine,
                              @Value("${foremen.mail.from:}") String from,
                              @Value("${spring.mail.host:}") String mailHost,
                              @Value("${foremen.notifications.sendgrid.api-key:}") String sendGridApiKey,
                              @Value("${foremen.notifications.sendgrid.from:}") String sendGridFrom,
                              @Value("${foremen.notifications.sendgrid.from-name:Foremen}") String sendGridFromName,
                              @Value("${foremen.notifications.sendgrid.url:" + SENDGRID_URL + "}") String sendGridUrl) {
        this.mailSender = mailSender;
        this.templateEngine = templateEngine;
        this.from = from;
        this.mailHost = mailHost;
        this.sendGridApiKey = sendGridApiKey;
        this.sendGridFrom = sendGridFrom;
        this.sendGridFromName = sendGridFromName;
        this.sendGridUrl = sendGridUrl;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5_000);
        factory.setReadTimeout(10_000);
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    @Override
    public NotificationChannel channel() {
        return NotificationChannel.EMAIL;
    }

    boolean sendGridConfigured() {
        return sendGridApiKey != null && !sendGridApiKey.isBlank()
                && sendGridFrom != null && !sendGridFrom.isBlank();
    }

    @Override
    public boolean isConfigured() {
        return sendGridConfigured() || (mailHost != null && !mailHost.isBlank());
    }

    @Override
    public SendResult send(UserEntity recipient, ChannelAddress address, RenderedMessage message) {
        String to = recipient.getEmail();
        if (to == null || to.isBlank()) {
            return SendResult.failed("recipient has no e-mail address");
        }
        try {
            ComposedMessage composed = message.composed();
            Context context = new Context(message.locale());
            context.setVariable("subject", composed.subject());
            context.setVariable("title", composed.title());
            context.setVariable("body", composed.body());
            context.setVariable("link", composed.link());
            String html = templateEngine.process(TEMPLATE, context);
            if (sendGridConfigured()) {
                return sendViaSendGrid(to, composed, html);
            }
            return sendViaSmtp(to, composed, html);
        } catch (Exception ex) {
            return SendResult.failed(ProviderErrors.describe(ex));
        }
    }
    private SendResult sendViaSendGrid(String to, ComposedMessage composed, String html) {
        String ref = UUID.randomUUID().toString();
        Map<String, Object> payload = Map.of(
                "personalizations", List.of(Map.of("to", List.of(Map.of("email", to)))),
                "from", Map.of("email", sendGridFrom, "name", sendGridFromName),
                "subject", composed.subject(),
                "custom_args", Map.of("foremen_ref", ref),
                "content", List.of(
                        Map.of("type", "text/plain", "value", composed.text()),
                        Map.of("type", "text/html", "value", html)));
        try {
            restClient.post()
                    .uri(sendGridUrl)
                    .header("Authorization", "Bearer " + sendGridApiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .toBodilessEntity();
            return SendResult.ok(ref);
        } catch (RestClientResponseException ex) {
            String detail = ex.getResponseBodyAsString();
            return SendResult.failed(ProviderErrors.describe(new RuntimeException(
                    "SendGrid HTTP " + ex.getStatusCode().value() + ": "
                            + (detail == null || detail.isBlank() ? "no body" : detail)), sendGridApiKey));
        }
    }

    private SendResult sendViaSmtp(String to, ComposedMessage composed, String html) throws Exception {
        MimeMessage mime = mailSender.createMimeMessage();
        MimeMessageHelper helper = new MimeMessageHelper(mime, true, StandardCharsets.UTF_8.name());
        if (from != null && !from.isBlank()) {
            helper.setFrom(from);
        }
        helper.setTo(to);
        helper.setSubject(composed.subject());
        helper.setText(composed.text(), html);
        mailSender.send(mime);
        return SendResult.ok();
    }
}
