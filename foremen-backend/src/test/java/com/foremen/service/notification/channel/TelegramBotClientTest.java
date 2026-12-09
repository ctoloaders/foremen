package com.foremen.service.notification.channel;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClient;

import com.sun.net.httpserver.HttpServer;

/**
 * FOR-05-07c task 10.4: {@link TelegramBotClient} against a stubbed local endpoint; error messages must
 * never contain the bot token or the webhook secret.
 *
 * <p><b>Validates: Requirements 12.2, 12.6, 9.6</b>
 */
class TelegramBotClientTest {

    private static final String TOKEN = "123456789:AAH-secret_bot_token";
    private static final String SECRET = "hook-secret-0123456789";

    private HttpServer server;
    private final List<String> paths = new CopyOnWriteArrayList<>();
    private final List<String> bodies = new CopyOnWriteArrayList<>();
    private volatile int status = 200;
    private volatile String responseBody = "{\"ok\":true}";
    private TelegramBotClient client;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            paths.add(exchange.getRequestURI().getRawPath());
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] out = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
        client = clientAt("http://127.0.0.1:" + server.getAddress().getPort());
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private static TelegramBotClient clientAt(String baseUrl) {
        NotificationChannelsProperties props = new NotificationChannelsProperties("http://localhost:3000",
                new NotificationChannelsProperties.Telegram(TOKEN, "bot", SECRET, "https://x.test/hook"), null, null);
        TelegramBotClient c = new TelegramBotClient(props);
        ReflectionTestUtils.setField(c, "restClient", RestClient.builder().baseUrl(baseUrl).build());
        return c;
    }

    @Test
    @DisplayName("sendMessage and setWebhook post to the bot endpoints; setWebhook carries secret_token and allowed_updates")
    void happyPath() {
        assertThat(client.sendMessage("42", "hi").success()).isTrue();
        assertThat(client.setWebhook("https://x.test/hook", SECRET).success()).isTrue();
        assertThat(paths.get(0)).endsWith("/sendMessage");
        assertThat(paths.get(1)).endsWith("/setWebhook");
        assertThat(bodies.get(1)).contains("\"secret_token\":\"" + SECRET + "\"").contains("\"allowed_updates\":[\"message\"]");
    }

    @Test
    @DisplayName("an HTTP error carries the status and the description but never the token or the secret")
    void httpErrorHasNoSecrets() {
        status = 401;
        responseBody = "{\"ok\":false,\"description\":\"Unauthorized bot" + TOKEN + " secret " + SECRET + "\"}";
        SendResult send = client.sendMessage("42", "hi");
        SendResult hook = client.setWebhook("https://x.test/hook", SECRET);
        for (SendResult r : List.of(send, hook)) {
            assertThat(r.success()).isFalse();
            assertThat(r.errorMessage()).contains("Telegram HTTP 401")
                    .doesNotContain(TOKEN).doesNotContain("AAH-secret_bot_token");
        }
        // the webhook secret is only known to (and masked in) setWebhook calls
        assertThat(hook.errorMessage()).doesNotContain(SECRET);
    }

    @Test
    @DisplayName("a connection failure reports only the exception class, never the request URL with the token")
    void connectionFailureHasNoToken() {
        int port = server.getAddress().getPort();
        server.stop(0);
        SendResult r = clientAt("http://127.0.0.1:" + port).sendMessage("42", "hi");
        assertThat(r.success()).isFalse();
        assertThat(r.errorMessage()).startsWith("Telegram request failed").doesNotContain(TOKEN)
                .doesNotContain("AAH-secret_bot_token");
    }

    @Test
    @DisplayName("a blank token fails without any request")
    void blankToken() {
        NotificationChannelsProperties props = new NotificationChannelsProperties("http://localhost:3000",
                new NotificationChannelsProperties.Telegram("", "", "", ""), null, null);
        SendResult r = new TelegramBotClient(props).sendMessage("42", "hi");
        assertThat(r.success()).isFalse();
        assertThat(r.errorMessage()).contains("not configured");
    }
}
