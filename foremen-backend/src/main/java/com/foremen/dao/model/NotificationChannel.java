package com.foremen.dao.model;

/**
 * FOR-05-07c: external delivery channel of a notification. IN_APP is deliberately absent: the in-app
 * notification is always on and is not a configurable channel.
 */
public enum NotificationChannel {
    EMAIL,
    TELEGRAM,
    WHATSAPP,
    SMS
}
