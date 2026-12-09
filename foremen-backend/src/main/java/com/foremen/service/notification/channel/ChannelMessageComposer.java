package com.foremen.service.notification.channel;

import java.util.Locale;

import org.springframework.stereotype.Component;

import com.foremen.service.messagetemplate.MessageTemplateService;

/**
 * FOR-05-07c (Requirements 8.6-8.8): builds the external-channel message from the stored
 * {@code title}, the {@code body} and the {@code deepLink}. No bundle lookups: the title is already
 * localized at creation (R8.9).
 */
@Component
public class ChannelMessageComposer {

    /** SMS text limit (R8.8). */
    public static final int SMS_MAX_LENGTH = 320;

    private static final String ELLIPSIS = "…";

    /**
     * @param subject e-mail subject: rendered {@code notification.email.subjectPrefix} + title
     * @param title   stored title
     * @param body    body, or null when blank
     * @param link    absolute URL, or null when the notification has no deep link
     * @param text    plain text: title, body, link on separate lines
     */
    public record ComposedMessage(String subject, String title, String body, String link, String text) { }

    private final MessageTemplateService templates;
    private final NotificationChannelsProperties properties;

    public ComposedMessage compose(String title, String body, String deepLink, Locale recipientLocale) {
        String safeTitle = title == null ? "" : title;
        String safeBody = body == null || body.isBlank() ? null : body;
        String link = absoluteLink(deepLink);

        StringBuilder text = new StringBuilder(safeTitle);
        if (safeBody != null) {
            text.append('\n').append(safeBody);
        }
        if (link != null) {
            text.append('\n').append(link);
        }

        String prefix = templates.tryRender(MessageTemplateService.EMAIL_SUBJECT_PREFIX_KEY,
                recipientLocale, null).orElse("");
        return new ComposedMessage(prefix + safeTitle, safeTitle, safeBody, link, text.toString());
    }

    /**
     * SMS text limited to {@value #SMS_MAX_LENGTH} characters. When too long, the title/body part is
     * truncated with an ellipsis and the link is kept (R8.8).
     */
    public String smsText(ComposedMessage message) {
        String text = message.text();
        if (text.length() <= SMS_MAX_LENGTH) {
            return text;
        }
        String link = message.link();
        if (link == null || link.length() + 2 >= SMS_MAX_LENGTH) {
            return text.substring(0, SMS_MAX_LENGTH - 1) + ELLIPSIS;
        }
        String head = text.substring(0, text.length() - link.length() - 1); // without "\n<link>"
        int room = SMS_MAX_LENGTH - link.length() - 1 - ELLIPSIS.length();
        return head.substring(0, Math.max(0, Math.min(room, head.length()))) + ELLIPSIS + "\n" + link;
    }

    private String absoluteLink(String deepLink) {
        if (deepLink == null || deepLink.isBlank()) {
            return null;
        }
        String trimmed = deepLink.trim();
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            return trimmed;
        }
        String base = properties.publicBaseUrl() == null ? "" : properties.publicBaseUrl();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base + (trimmed.startsWith("/") ? trimmed : "/" + trimmed);
    }

    public ChannelMessageComposer(MessageTemplateService templates, NotificationChannelsProperties properties) {
        this.templates = templates;
        this.properties = properties;
    }
}
