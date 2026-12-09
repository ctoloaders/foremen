package com.foremen.service.notification.channel;

import java.util.Locale;
import java.util.Map;

import com.foremen.service.notification.channel.ChannelMessageComposer.ComposedMessage;

/**
 * FOR-05-07c (Requirement 9.1): everything a sender needs for one notification. {@code type} and
 * {@code params} are used by the WhatsApp sender to pick an approved template version.
 *
 * @param type     notification type (template key)
 * @param params   raw placeholder values the title was rendered from; may be null
 * @param locale   recipient locale
 * @param composed composed title, body, link and plain text
 */
public record RenderedMessage(String type, Map<String, Object> params, Locale locale, ComposedMessage composed) {
}
