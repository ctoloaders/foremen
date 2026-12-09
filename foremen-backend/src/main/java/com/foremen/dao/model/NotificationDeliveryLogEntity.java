package com.foremen.dao.model;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * FOR-05-07c (Requirement 10.1): one row per real delivery attempt through an external channel.
 * Maps {@code notification_delivery_log} (changeset {@code 403}). {@code notification} is nullable
 * (ON DELETE SET NULL).
 */
@Entity
@Table(name = "notification_delivery_log")
@Getter
@Setter
@NoArgsConstructor
public class NotificationDeliveryLogEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "notification_id")
    private NotificationEntity notification;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private UserEntity user;

    @Enumerated(EnumType.STRING)
    @Column(name = "channel", nullable = false, length = 16)
    private NotificationChannel channel;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private DeliveryStatus status;

    /** Rendered text that was sent. */
    @Column(name = "body", nullable = false, columnDefinition = "TEXT")
    private String body;

    @Column(name = "error_message", length = 1000)
    private String errorMessage;

    /** Provider message id (SendGrid foremen_ref or Twilio SID); key for webhook lookups. */
    @Column(name = "provider_message_id", length = 100)
    private String providerMessageId;

    /** Outcome reported by the provider webhook; null until an event arrives. */
    @Enumerated(EnumType.STRING)
    @Column(name = "delivery_status", length = 20)
    private ProviderDeliveryStatus deliveryStatus;

    @Column(name = "delivery_status_at")
    private OffsetDateTime deliveryStatusAt;

    @Column(name = "delivery_error", length = 1000)
    private String deliveryError;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt = LocalDateTime.now();
}
