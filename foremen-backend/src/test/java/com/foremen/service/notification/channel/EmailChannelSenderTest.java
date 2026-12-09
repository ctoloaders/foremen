package com.foremen.service.notification.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSender;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.IContext;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.foremen.dao.model.UserEntity;
import com.foremen.service.notification.channel.ChannelMessageComposer.ComposedMessage;
import com.sun.net.httpserver.HttpServer;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;

/**
 * FOR-05-07c task 9.7: {@link EmailChannelSender} SendGrid path (stubbed local HTTP endpoint) versus the
 * SMTP fallback.
 *
 * <p><b>Validates: Requirements 20.3, 9.2</b>
 */
class EmailChannelSenderTest {

    private static final String API_KEY = "SG.unit-test-secret-key";

    private HttpServer server;
    private final List<String> bodies = new CopyOnWriteArrayList<>();
    private final List<String> authHeaders = new CopyOnWriteArrayList<>();
    private volatile int responseStatus = 202;
    private volatile String responseBody = "";

    private JavaMailSender mailSender;
    private TemplateEngine templateEngine;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v3/mail/send", exchange -> {
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            authHeaders.add(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] out = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(responseStatus, out.length == 0 ? -1 : out.length);
            if (out.length > 0) {
                exchange.getResponseBody().write(out);
            }
            exchange.close();
        });
        server.start();
        mailSender = mock(JavaMailSender.class);
        when(mailSender.createMimeMessage()).thenReturn(new MimeMessage(Session.getInstance(new Properties())));
        templateEngine = mock(TemplateEngine.class);
        when(templateEngine.process(eq(EmailChannelSender.TEMPLATE), any(IContext.class))).thenReturn("<html>hi</html>");
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v3/mail/send";
    }

    private EmailChannelSender sender(String apiKey, String sgFrom, String smtpHost) {
        return new EmailChannelSender(mailSender, templateEngine, "noreply@foremen.test", smtpHost,
                apiKey, sgFrom, "Foremen", url());
    }

    private static UserEntity recipient(String email) {
        UserEntity u = new UserEntity();
        u.setEmail(email);
        return u;
    }

    private static RenderedMessage message() {
        return new RenderedMessage("notification.generic", Map.of(), Locale.forLanguageTag("pl"),
                new ComposedMessage("Subject", "Title", "Body", "https://app.test/x", "Body text"));
    }

    @Test
    @DisplayName("SendGrid path posts the mail with custom_args foremen_ref and returns the same ref")
    void sendGridPath() throws Exception {
        EmailChannelSender sender = sender(API_KEY, "from@foremen.test", "");

        SendResult result = sender.send(recipient("to@example.com"), null, message());

        assertThat(result.success()).isTrue();
        assertThat(result.providerMessageId()).isNotBlank();
        assertThat(bodies).hasSize(1);
        assertThat(authHeaders.get(0)).isEqualTo("Bearer " + API_KEY);
        JsonNode json = new ObjectMapper().readTree(bodies.get(0));
        assertThat(json.at("/custom_args/foremen_ref").asText()).isEqualTo(result.providerMessageId());
        assertThat(json.at("/personalizations/0/to/0/email").asText()).isEqualTo("to@example.com");
        assertThat(json.at("/from/email").asText()).isEqualTo("from@foremen.test");
        assertThat(json.get("subject").asText()).isEqualTo("Subject");
        verify(mailSender, never()).send(any(MimeMessage.class));
    }

    @Test
    @DisplayName("each SendGrid send gets its own ref")
    void refsAreUnique() {
        EmailChannelSender sender = sender(API_KEY, "from@foremen.test", "");
        String a = sender.send(recipient("to@example.com"), null, message()).providerMessageId();
        String b = sender.send(recipient("to@example.com"), null, message()).providerMessageId();
        assertThat(a).isNotEqualTo(b);
    }

    @Test
    @DisplayName("a SendGrid HTTP error fails the send without a ref and without leaking the API key")
    void sendGridError() {
        responseStatus = 401;
        responseBody = "{\"errors\":[{\"message\":\"invalid key " + API_KEY + "\"}]}";
        SendResult result = sender(API_KEY, "from@foremen.test", "").send(recipient("to@example.com"), null, message());

        assertThat(result.success()).isFalse();
        assertThat(result.providerMessageId()).isNull();
        assertThat(result.errorMessage()).contains("401").doesNotContain(API_KEY);
    }

    @Test
    @DisplayName("without a SendGrid key the SMTP fallback is used, no HTTP call is made and no ref is returned")
    void smtpFallback() {
        EmailChannelSender sender = sender("", "", "smtp.test");

        assertThat(sender.isConfigured()).isTrue();
        SendResult result = sender.send(recipient("to@example.com"), null, message());

        assertThat(result.success()).isTrue();
        assertThat(result.providerMessageId()).isNull();
        assertThat(bodies).isEmpty();
        verify(mailSender).send(any(MimeMessage.class));
    }

    @Test
    @DisplayName("neither SendGrid nor SMTP configured: sender reports not configured")
    void notConfigured() {
        assertThat(sender("", "", "").isConfigured()).isFalse();
        assertThat(sender(API_KEY, "", "").isConfigured()).isFalse();
    }

    @Test
    @DisplayName("a recipient without e-mail fails before any transport is used")
    void noRecipientEmail() {
        SendResult result = sender(API_KEY, "from@foremen.test", "").send(recipient(" "), null, message());
        assertThat(result.success()).isFalse();
        assertThat(bodies).isEmpty();
    }
}
