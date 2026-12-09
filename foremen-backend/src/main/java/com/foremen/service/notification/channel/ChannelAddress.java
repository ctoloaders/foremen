package com.foremen.service.notification.channel;

/**
 * FOR-05-07c (Requirement 9.1): the stored destination of a linked channel: Telegram {@code chat_id}
 * or {@code whatsapp:+E164}. {@link #NONE} for channels that use the user profile (EMAIL, SMS).
 */
public record ChannelAddress(String value) {

    public static final ChannelAddress NONE = new ChannelAddress(null);

    @Override
    public String toString() {
        return "ChannelAddress[***]";
    }
}
