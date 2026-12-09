package com.foremen.service.model;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;

import com.foremen.dao.model.DeliveryStatus;
import com.foremen.dao.model.NotificationChannel;
import com.foremen.dao.model.ProviderDeliveryStatus;

/**
 * FOR-05-07c (Requirements 11.1, 11.4): read model of a delivery-log row. {@code user} carries the
 * recipient's id and display name (the table's reference filter uses {@code user.id}).
 */
public record NotificationDeliveryLogServiceModel(
        Long id,
        UserRef user,
        LocalDateTime createdAt,
        NotificationChannel channel,
        DeliveryStatus status,
        String body,
        String errorMessage,
        ProviderDeliveryStatus deliveryStatus,
        OffsetDateTime deliveryStatusAt,
        String deliveryError
) {
    public record UserRef(Long id, String name) {
    }
}
