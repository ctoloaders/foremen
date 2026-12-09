package com.foremen.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.foremen.service.notification.channel.NotificationChannelsProperties;
import com.foremen.service.notification.channel.TelegramUpdateHandler;

/**
 * FOR-05-07c task 10.4: secret-header check of {@link TelegramBotWebhookController}.
 *
 * <p><b>Validates: Requirements 12.1, 12.2, 12.3, 13.4</b>
 */
class TelegramBotWebhookControllerTest {

    private static final String HEADER = "X-Telegram-Bot-Api-Secret-Token";
    private static final String SECRET = "unit-webhook-secret-0123";
    private static final String BODY = "{\"update_id\":1}";

    private TelegramUpdateHandler handler;

    @BeforeEach
    void setUp() {
        handler = mock(TelegramUpdateHandler.class);
    }

    private MockMvc mvc(String secret) {
        NotificationChannelsProperties props = new NotificationChannelsProperties("http://localhost:3000",
                new NotificationChannelsProperties.Telegram("tok", "bot", secret, ""), null, null);
        return MockMvcBuilders.standaloneSetup(new TelegramBotWebhookController(props, handler)).build();
    }

    @Test
    @DisplayName("valid secret header: 200 and the update is handled")
    void validSecret() throws Exception {
        mvc(SECRET).perform(post("/api/public/telegram/webhook").header(HEADER, SECRET)
                .contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isOk());
        verify(handler).handle(BODY);
    }

    @Test
    @DisplayName("missing or wrong secret header: 401 and nothing is handled")
    void missingOrWrongSecret() throws Exception {
        MockMvc mvc = mvc(SECRET);
        mvc.perform(post("/api/public/telegram/webhook").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/public/telegram/webhook").header(HEADER, "wrong")
                .contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/public/telegram/webhook").header(HEADER, SECRET + "x")
                .contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isUnauthorized());
        verify(handler, never()).handle(any());
    }

    @Test
    @DisplayName("unconfigured secret: 403 even when a header is sent")
    void unconfiguredSecret() throws Exception {
        for (String blank : new String[] { "", "  " }) {
            mvc(blank).perform(post("/api/public/telegram/webhook").header(HEADER, "anything")
                    .contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isForbidden());
            mvc(blank).perform(post("/api/public/telegram/webhook").contentType(MediaType.APPLICATION_JSON)
                    .content(BODY)).andExpect(status().isForbidden());
        }
        verify(handler, never()).handle(any());
    }

    @Test
    @DisplayName("a processing failure still answers 200 so Telegram does not retry")
    void processingFailureStill200() throws Exception {
        doThrow(new IllegalStateException("boom")).when(handler).handle(any());
        mvc(SECRET).perform(post("/api/public/telegram/webhook").header(HEADER, SECRET)
                .contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isOk());
    }
}
