package com.foremen.service.notification.channel;

/**
 * FOR-05-07c (Requirement 7.1): published by {@code NotificationService.create} after the notification
 * is persisted. Carries ids only; the fan-out reloads the data in its own thread.
 */
public record NotificationCreatedEvent(Long notificationId, Long recipientUserId) {
}
