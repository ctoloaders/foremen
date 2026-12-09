package com.foremen.service.model;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;

import com.foremen.dao.model.DeliveryStatus;
import com.foremen.dao.model.NotificationChannel;
import com.foremen.dao.model.ProviderDeliveryStatus;
import com.foremen.service.model.NotificationDeliveryLogServiceModel.UserRef;

/** FOR-05-07c: extended read model of a delivery-log row (same shape; the log is read-only). */
public record NotificationDeliveryLogServiceExtendedModel(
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
}
