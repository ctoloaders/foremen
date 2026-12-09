package com.foremen.service.notification.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * FOR-05-07c task 10.4: {@link TelegramWebhookRegistrar}.
 *
 * <p><b>Validates: Requirement 12.6</b>
 */
class TelegramWebhookRegistrarTest {

    private static final String URL = "https://example.test/api/public/telegram/webhook";
    private static final String SECRET = "reg-secret-0123456789";

    private TelegramBotClient botClient;

    @BeforeEach
    void setUp() {
        botClient = mock(TelegramBotClient.class);
    }

    private TelegramWebhookRegistrar registrar(String token, String url, String secret) {
        NotificationChannelsProperties props = new NotificationChannelsProperties("http://localhost:3000",
                new NotificationChannelsProperties.Telegram(token, "bot", secret, url), null, null);
        return new TelegramWebhookRegistrar(props, botClient);
    }

    @Test
    @DisplayName("on startup: setWebhook is called once with the url and the secret")
    void callsSetWebhookOnce() {
        when(botClient.setWebhook(URL, SECRET)).thenReturn(SendResult.ok());
        registrar("tok", URL, SECRET).onApplicationReady();
        verify(botClient, times(1)).setWebhook(URL, SECRET);
    }

    @Test
    @DisplayName("calling it twice is safe (idempotent)")
    void safeTwice() {
        when(botClient.setWebhook(URL, SECRET)).thenReturn(SendResult.ok());
        TelegramWebhookRegistrar registrar = registrar("tok", URL, SECRET);
        assertThat(registrar.register()).isTrue();
        assertThat(registrar.register()).isTrue();
        verify(botClient, times(2)).setWebhook(URL, SECRET);
    }

    @Test
    @DisplayName("a failed or throwing setWebhook never propagates")
    void failureTolerant() {
        when(botClient.setWebhook(URL, SECRET)).thenReturn(SendResult.failed("Telegram HTTP 400: bad url"));
        assertThat(registrar("tok", URL, SECRET).register()).isFalse();

        when(botClient.setWebhook(URL, SECRET)).thenThrow(new IllegalStateException("boom"));
        assertThatCode(() -> registrar("tok", URL, SECRET).onApplicationReady()).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("no-op when the url, the secret or the token is empty")
    void noOpWhenNotConfigured() {
        assertThat(registrar("tok", "", SECRET).register()).isFalse();
        assertThat(registrar("tok", URL, "").register()).isFalse();
        assertThat(registrar("", URL, SECRET).register()).isFalse();
        registrar("", "", "").onApplicationReady();
        verify(botClient, never()).setWebhook(anyString(), anyString());
    }
}
