package com.foremen.service.mail;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * Single outbound transport for the transactional e-mails (OTP login code, invitations, password
 * reset). Sends through Twilio SendGrid (Mail Send v3) when {@code foremen.notifications.sendgrid.api-key}
 * and {@code foremen.notifications.sendgrid.from} are set, the same account the notification EMAIL
 * channel uses. Without them (local/dev) it falls back to the Spring Mail SMTP setup.
 */
@Slf4j
@Component
public class MailTransport {

    static final String SENDGRID_URL = "https://api.sendgrid.com/v3/mail/send";

    private final JavaMailSender javaMailSender;
    private final String smtpFrom;
    private final String sendGridApiKey;
    private final String sendGridFrom;
    private final String sendGridFromName;
    private final String sendGridUrl;
    private final RestClient restClient;

    public MailTransport(JavaMailSender javaMailSender,
                         @Value("${foremen.mail.from:}") String smtpFrom,
                         @Value("${foremen.notifications.sendgrid.api-key:}") String sendGridApiKey,
                         @Value("${foremen.notifications.sendgrid.from:}") String sendGridFrom,
                         @Value("${foremen.notifications.sendgrid.from-name:Foremen}") String sendGridFromName,
                         @Value("${foremen.notifications.sendgrid.url:" + SENDGRID_URL + "}") String sendGridUrl) {
        this.javaMailSender = javaMailSender;
        this.smtpFrom = smtpFrom;
        this.sendGridApiKey = sendGridApiKey;
        this.sendGridFrom = sendGridFrom;
        this.sendGridFromName = sendGridFromName;
        this.sendGridUrl = sendGridUrl;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5_000);
        factory.setReadTimeout(10_000);
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    boolean sendGridConfigured() {
        return sendGridApiKey != null && !sendGridApiKey.isBlank()
                && sendGridFrom != null && !sendGridFrom.isBlank();
    }

    /** Sends an HTML message. Any failure is thrown so the caller's transaction rolls back. */
    public void sendHtml(String toEmail, String subject, String htmlBody) {
        if (sendGridConfigured()) {
            sendViaSendGrid(toEmail, subject, htmlBody);
        } else {
            sendViaSmtp(toEmail, subject, htmlBody);
        }
    }

    private void sendViaSendGrid(String toEmail, String subject, String htmlBody) {
        Map<String, Object> payload = Map.of(
                "personalizations", List.of(Map.of("to", List.of(Map.of("email", toEmail)))),
                "from", Map.of("email", sendGridFrom, "name", sendGridFromName),
                "subject", subject,
                "content", List.of(Map.of("type", "text/html", "value", htmlBody)));
        try {
            restClient.post()
                    .uri(sendGridUrl)
                    .header("Authorization", "Bearer " + sendGridApiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException ex) {
            throw new IllegalStateException("SendGrid HTTP " + ex.getStatusCode().value() + ": "
                    + ex.getResponseBodyAsString(), ex);
        }
    }

    private void sendViaSmtp(String toEmail, String subject, String htmlBody) {
        try {
            MimeMessage message = javaMailSender.createMimeMessage();
            MimeMessageHelper helper =
                    new MimeMessageHelper(message, false, StandardCharsets.UTF_8.name());
            if (smtpFrom != null && !smtpFrom.isBlank()) {
                helper.setFrom(smtpFrom);
            }
            helper.setTo(toEmail);
            helper.setSubject(subject);
            helper.setText(htmlBody, true);
            javaMailSender.send(message);
        } catch (Exception e) {
            throw new IllegalStateException("SMTP send failed", e);
        }
    }
}
