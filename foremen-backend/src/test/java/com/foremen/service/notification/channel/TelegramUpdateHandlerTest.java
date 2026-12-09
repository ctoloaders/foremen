package com.foremen.service.notification.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Locale;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.support.ResourceBundleMessageSource;

import com.foremen.config.i18n.MessageResolver;
import com.foremen.service.notification.channel.ChannelLinkService.TelegramLinkResult;

/**
 * FOR-05-07c task 10.4: {@link TelegramUpdateHandler} behaviour for the notification bot.
 *
 * <p><b>Validates: Requirements 12.1, 12.2, 12.3, 12.4, 12.5, 12.7</b>
 */
class TelegramUpdateHandlerTest {

    private static final String TOKEN = "abcdefghijklmnopqrstuvwxyz0123456789ABCDEFG";
    private static final long CHAT = 424242L;

    private ChannelLinkService linkService;
    private TelegramBotClient botClient;
    private MessageResolver messages;
    private TelegramUpdateHandler handler;

    @BeforeEach
    void setUp() {
        linkService = mock(ChannelLinkService.class);
        botClient = mock(TelegramBotClient.class);
        when(botClient.sendMessage(anyString(), anyString())).thenReturn(SendResult.ok());
        ResourceBundleMessageSource source = new ResourceBundleMessageSource();
        source.setBasename("messages");
        source.setDefaultEncoding("UTF-8");
        source.setUseCodeAsDefaultMessage(true);
        messages = new MessageResolver(source);
        handler = new TelegramUpdateHandler(linkService, botClient, messages);
    }

    private static String update(String chatType, long chatId, String text) {
        return "{\"update_id\":1,\"message\":{\"message_id\":5,\"chat\":{\"id\":" + chatId + ",\"type\":\""
                + chatType + "\"},\"text\":\"" + text + "\"}}";
    }

    private String reply() {
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(botClient).sendMessage(eq(String.valueOf(CHAT)), text.capture());
        return text.getValue();
    }

    private String ru(String key) {
        return messages.resolve(key, null, Locale.of("ru"));
    }

    private String pl(String key) {
        return messages.resolve(key, null, Locale.of("pl"));
    }

    @Test
    @DisplayName("/start link_<token> valid: consumes the token for the chat and replies 'linked' in the user's locale")
    void validLinkRepliesInUserLocale() {
        when(linkService.consumeTelegram(TOKEN, CHAT)).thenReturn(new TelegramLinkResult("LINKED", "ru"));
        handler.handle(update("private", CHAT, "/start link_" + TOKEN));
        assertThat(reply()).isEqualTo(ru(TelegramUpdateHandler.LINKED));

        botClient = mock(TelegramBotClient.class);
        when(botClient.sendMessage(anyString(), anyString())).thenReturn(SendResult.ok());
        handler = new TelegramUpdateHandler(linkService, botClient, messages);
        when(linkService.consumeTelegram(TOKEN, CHAT)).thenReturn(new TelegramLinkResult("LINKED", "pl"));
        handler.handle(update("private", CHAT, "/start link_" + TOKEN));
        assertThat(reply()).isEqualTo(pl(TelegramUpdateHandler.LINKED));
    }

    @Test
    @DisplayName("/start link_<token> invalid or expired: the 'invalid' reply in both languages")
    void invalidTokenRepliesInvalid() {
        when(linkService.consumeTelegram(TOKEN, CHAT)).thenReturn(new TelegramLinkResult("INVALID", null));
        handler.handle(update("private", CHAT, "/start link_" + TOKEN));
        assertThat(reply()).contains(ru(TelegramUpdateHandler.INVALID)).contains(pl(TelegramUpdateHandler.INVALID));
    }

    @Test
    @DisplayName("/start link_ with a malformed token is 'invalid' without consuming anything")
    void malformedTokenIsInvalidWithoutLookup() {
        handler.handle(update("private", CHAT, "/start link_short"));
        assertThat(reply()).contains(pl(TelegramUpdateHandler.INVALID));
        verifyNoInteractions(linkService);
    }

    @Test
    @DisplayName("/start without payload, /help and other text reply with the help text; no link lookup")
    void helpReplies() {
        for (String text : new String[] { "/start", "/help", "hello there", "/start other_payload" }) {
            botClient = mock(TelegramBotClient.class);
            when(botClient.sendMessage(anyString(), anyString())).thenReturn(SendResult.ok());
            handler = new TelegramUpdateHandler(linkService, botClient, messages);
            handler.handle(update("private", CHAT, text));
            assertThat(reply()).as(text).contains(ru(TelegramUpdateHandler.HELP))
                    .contains(pl(TelegramUpdateHandler.HELP));
        }
        verifyNoInteractions(linkService);
    }

    @Test
    @DisplayName("group chats, non-message updates and malformed JSON are ignored: no reply, no lookup")
    void ignoredUpdates() {
        handler.handle(update("group", -100500L, "/start link_" + TOKEN));
        handler.handle(update("supergroup", -100501L, "/help"));
        handler.handle("{\"update_id\":2,\"callback_query\":{\"id\":\"x\"}}");
        handler.handle("{\"update_id\":3,\"edited_message\":{\"chat\":{\"id\":1,\"type\":\"private\"}}}");
        handler.handle("not json");
        handler.handle(null);
        verify(botClient, never()).sendMessage(anyString(), anyString());
        verifyNoInteractions(linkService);
    }

    @Test
    @DisplayName("a processing failure never throws; the user gets the generic error reply")
    void failureDoesNotThrow() {
        when(linkService.consumeTelegram(any(), anyLong())).thenThrow(new IllegalStateException("db down"));
        assertThatCode(() -> handler.handle(update("private", CHAT, "/start link_" + TOKEN))).doesNotThrowAnyException();
        assertThat(reply()).contains(pl(TelegramUpdateHandler.ERROR));

        when(botClient.sendMessage(anyString(), anyString())).thenThrow(new IllegalStateException("send failed"));
        assertThatCode(() -> handler.handle(update("private", CHAT, "/help"))).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("a failed reply is tolerated")
    void failedReplyTolerated() {
        when(botClient.sendMessage(anyString(), anyString())).thenReturn(SendResult.failed("Telegram HTTP 403: blocked"));
        assertThatCode(() -> handler.handle(update("private", CHAT, "/help"))).doesNotThrowAnyException();
    }
}
