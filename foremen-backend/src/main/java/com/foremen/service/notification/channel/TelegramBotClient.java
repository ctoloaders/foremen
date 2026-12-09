package com.foremen.service.notification.channel;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * FOR-05-07c (Requirements 12.2, 12.6): thin Telegram Bot API client shared by the notification
 * sender, the webhook update handler and the webhook registrar. It owns the API base URL, the bot
 * token and the connect/read timeouts.
 *
 * <p>The bot token is part of the request URL, so results are built from the HTTP status and the API
 * {@code description} only, never from an exception message (connection and timeout exceptions can
 * embed the URL). Methods never throw; failures come back as {@link SendResult#failed(String)}.
 */
@Component
public class TelegramBotClient {

    static final int CONNECT_TIMEOUT_MS = 5_000;
    static final int READ_TIMEOUT_MS = 10_000;
    static final String API_BASE = "https://api.telegram.org";

    private final NotificationChannelsProperties properties;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final RestClient restClient;

    public TelegramBotClient(NotificationChannelsProperties properties) {
        this.properties = properties;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(CONNECT_TIMEOUT_MS);
        factory.setReadTimeout(READ_TIMEOUT_MS);
        this.restClient = RestClient.builder().baseUrl(API_BASE).requestFactory(factory).build();
    }

    /** True when a bot token is configured. */
    public boolean isConfigured() {
        return properties.telegram().configured();
    }

    /** Calls {@code sendMessage} with link previews disabled. */
    public SendResult sendMessage(String chatId, String text) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("chat_id", chatId);
        payload.put("text", text);
        payload.put("disable_web_page_preview", true);
        return call("sendMessage", payload);
    }

    /** Calls {@code setWebhook} with a {@code secret_token} and {@code allowed_updates=["message"]}. */
    public SendResult setWebhook(String url, String secretToken) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("url", url);
        payload.put("secret_token", secretToken);
        payload.put("allowed_updates", List.of("message"));
        return call("setWebhook", payload);
    }

    private SendResult call(String method, Map<String, Object> payload) {
        String token = properties.telegram().botToken();
        if (token.isBlank()) {
            return SendResult.failed("Telegram bot token is not configured");
        }
        String secret = payload.get("secret_token") instanceof String s ? s : null;
        try {
            restClient.post()
                    .uri("/bot{token}/" + method, token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .toBodilessEntity();
            return SendResult.ok();
        } catch (RestClientResponseException ex) {
            return SendResult.failed(ProviderErrors.sanitize(
                    "Telegram HTTP " + ex.getStatusCode().value() + ": " + description(ex.getResponseBodyAsString()),
                    token, secret));
        } catch (Exception ex) {
            return SendResult.failed(ProviderErrors.sanitize(
                    "Telegram request failed: " + ex.getClass().getSimpleName(), token, secret));
        }
    }

    private String description(String body) {
        if (body == null || body.isBlank()) {
            return "no description";
        }
        try {
            JsonNode node = objectMapper.readTree(body);
            String text = node.path("description").asText("");
            return text.isBlank() ? "no description" : text;
        } catch (Exception ex) {
            return "unparseable response";
        }
    }
}
