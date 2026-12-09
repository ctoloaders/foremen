package com.foremen.service.notification.channel;

/**
 * FOR-05-07c (Requirement 9.1): outcome of one send attempt.
 *
 * @param success      true when the provider accepted the message
 * @param errorMessage credential-free provider error (at most 1000 characters); null on success
 * @param sentText     text actually sent when it differs from the composed text (e.g. truncated SMS); may be null
 * @param providerMessageId provider message id (SendGrid foremen_ref or Twilio SID) used to correlate
 *                          delivery-status webhooks; may be null
 */
public record SendResult(boolean success, String errorMessage, String sentText, String providerMessageId) {

    public static SendResult ok() {
        return new SendResult(true, null, null, null);
    }

    /** Success with the provider message id. */
    public static SendResult ok(String providerMessageId) {
        return new SendResult(true, null, null, providerMessageId);
    }

    /** Success with the provider message id and the text actually sent (when it differs from the composed text). */
    public static SendResult ok(String providerMessageId, String sentText) {
        return new SendResult(true, null, sentText, providerMessageId);
    }

    public static SendResult failed(String errorMessage) {
        return new SendResult(false, errorMessage, null, null);
    }
}
