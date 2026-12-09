package com.foremen.dao.model;

/**
 * FOR-05-07c (Requirement 20): real delivery outcome reported later by the provider webhook.
 * Separate from {@link DeliveryStatus} (accepted / rejected at send time).
 */
public enum ProviderDeliveryStatus {
    DELIVERED,
    DEFERRED,
    BOUNCED,
    DROPPED,
    SPAM_REPORT,
    UNDELIVERED,
    FAILED;

    /** Every status except {@link #DEFERRED} is final. */
    public boolean isFinal() {
        return this != DEFERRED;
    }
}
