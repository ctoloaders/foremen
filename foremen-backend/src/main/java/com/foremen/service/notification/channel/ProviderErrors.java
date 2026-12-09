package com.foremen.service.notification.channel;

/**
 * FOR-05-07c (Requirements 9.6, 10.1): builds provider error texts for the delivery log. Known
 * secrets are replaced by {@code ***} and the result is truncated to 1000 characters. Callers pass
 * only the provider's own description, never an exception that may embed a request URL.
 */
final class ProviderErrors {

    static final int MAX_LENGTH = 1000;

    private ProviderErrors() {
    }

    static String sanitize(String text, String... secrets) {
        String result = text == null || text.isBlank() ? "unknown error" : text;
        for (String secret : secrets) {
            if (secret != null && secret.length() >= 4) {
                result = result.replace(secret, "***");
            }
        }
        // Telegram bot tokens in URLs: /bot<id>:<secret>/
        result = result.replaceAll("bot\\d+:[A-Za-z0-9_-]+", "bot***");
        return result.length() > MAX_LENGTH ? result.substring(0, MAX_LENGTH) : result;
    }

    /** Class name plus sanitized message of the root cause, for failures without a provider description. */
    static String describe(Throwable ex, String... secrets) {
        Throwable root = ex;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String message = root.getMessage();
        String text = root.getClass().getSimpleName() + (message == null ? "" : ": " + message);
        return sanitize(text, secrets);
    }
}
