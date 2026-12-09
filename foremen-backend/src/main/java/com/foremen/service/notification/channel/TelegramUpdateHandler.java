package com.foremen.service.notification.channel;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.foremen.config.i18n.MessageResolver;
import com.foremen.service.notification.channel.ChannelLinkService.TelegramLinkResult;

/**
 * FOR-05-07c (Requirements 12.1-12.5, 12.7): handles one Telegram Update posted to the notification
 * bot webhook. Only private-chat text messages are processed; everything else is ignored.
 *
 * <p>{@code /start link_<token>} with a well-formed token is exchanged for a channel binding and
 * answered in the linked user's locale; any other input gets the help text in Russian and Polish.
 * The method never throws, and the token is never written to the log.
 */
@Component
public class TelegramUpdateHandler {

    static final String LINKED = "notification.telegram.linked";
    static final String INVALID = "notification.telegram.invalid";
    static final String HELP = "notification.telegram.help";
    static final String ERROR = "notification.telegram.error";

    private static final Logger log = LoggerFactory.getLogger(TelegramUpdateHandler.class);

    private static final String LINK_PREFIX = "link_";
    private static final Pattern TOKEN = Pattern.compile("^[A-Za-z0-9_-]{20,64}$");
    private static final Pattern START = Pattern.compile("^/start(?:@\\w+)?(?:\\s+(\\S+))?\\s*$");
    private static final Locale RU = Locale.of("ru");
    private static final Locale PL = Locale.of("pl");

    private final ChannelLinkService linkService;
    private final TelegramBotClient botClient;
    private final MessageResolver messages;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public TelegramUpdateHandler(ChannelLinkService linkService, TelegramBotClient botClient,
            MessageResolver messages) {
        this.linkService = linkService;
        this.botClient = botClient;
        this.messages = messages;
    }

    /** Processes the raw Update JSON. Never throws. */
    public void handle(String updateJson) {
        Long chatId = null;
        try {
            JsonNode message = objectMapper.readTree(updateJson == null ? "" : updateJson).path("message");
            if (!message.isObject()) {
                return;
            }
            JsonNode chat = message.path("chat");
            if (!"private".equals(chat.path("type").asText(null)) || !chat.path("id").canConvertToLong()) {
                return;
            }
            chatId = chat.path("id").asLong();
            String text = message.path("text").isTextual() ? message.path("text").asText().trim() : "";
            reply(chatId, resolveReply(text, chatId));
        } catch (Exception ex) {
            log.warn("telegram update handling failed: {}", ex.getClass().getSimpleName());
            if (chatId != null) {
                try {
                    reply(chatId, bilingual(ERROR));
                } catch (Exception ignored) {
                    // already logged; the webhook still answers 200
                }
            }
        }
    }

    private String resolveReply(String text, long chatId) {
        Matcher start = START.matcher(text);
        if (!start.matches() || start.group(1) == null || !start.group(1).startsWith(LINK_PREFIX)) {
            return bilingual(HELP);
        }
        String token = start.group(1).substring(LINK_PREFIX.length());
        if (!TOKEN.matcher(token).matches()) {
            return bilingual(INVALID);
        }
        TelegramLinkResult result = linkService.consumeTelegram(token, chatId);
        if ("LINKED".equals(result.status())) {
            return messages.resolve(LINKED, null, localeOf(result.locale()));
        }
        return bilingual(INVALID);
    }

    private void reply(long chatId, String text) {
        SendResult result = botClient.sendMessage(String.valueOf(chatId), text);
        if (!result.success()) {
            log.warn("telegram reply failed: {}", result.errorMessage());
        }
    }

    private static Locale localeOf(String language) {
        return "ru".equalsIgnoreCase(language) ? RU : PL;
    }

    /** The user's locale is unknown here: answer in Russian and Polish. */
    private String bilingual(String key) {
        return messages.resolve(key, null, RU) + "\n\n" + messages.resolve(key, null, PL);
    }
}
