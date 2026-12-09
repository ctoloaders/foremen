package com.foremen.dao.model;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * FOR-05-07c (Requirement 2.1): per-user channel preference. Maps {@code user_notification_channels}
 * (changeset {@code 403}). A missing row means "default" (EMAIL on, the others off). Unique per
 * (user, channel); {@code address} (telegram chat id or whatsapp number) is unique per channel.
 */
@Entity
@Table(name = "user_notification_channels")
@Getter
@Setter
@NoArgsConstructor
public class UserNotificationChannelEntity extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private UserEntity user;

    @Enumerated(EnumType.STRING)
    @Column(name = "channel", nullable = false, length = 16)
    private NotificationChannel channel;

    @Column(name = "enabled", nullable = false)
    private boolean enabled = false;

    /** Telegram chat id or {@code whatsapp:+E164}; null while not linked. */
    @Column(name = "address", length = 64)
    private String address;

    @Column(name = "linked_at")
    private LocalDateTime linkedAt;
}
