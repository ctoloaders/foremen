package com.foremen.dao.model;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.foremen.service.notification.channel.WhatsAppTemplateStatus;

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
 * FOR-05-07c (Requirement 18.1): one submitted WhatsApp template version per template and locale. Maps
 * {@code message_template_whatsapp} (changeset {@code 406}).
 */
@Entity
@Table(name = "message_template_whatsapp")
@Getter
@Setter
@NoArgsConstructor
public class MessageTemplateWhatsAppEntity extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "template_id", nullable = false)
    private MessageTemplateEntity template;

    /** {@code ru} or {@code pl}. */
    @Column(name = "locale", nullable = false, length = 2)
    private String locale;

    @Column(name = "version", nullable = false)
    private int version;

    /** SHA-256 hex of the WhatsApp text this version was built from. */
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.CHAR)
    @Column(name = "text_hash", nullable = false, length = 64, columnDefinition = "CHAR(64)")
    private String textHash;

    @Column(name = "twilio_content_sid", length = 64)
    private String twilioContentSid;

    @Column(name = "approval_name", nullable = false, length = 128)
    private String approvalName;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private WhatsAppTemplateStatus status = WhatsAppTemplateStatus.PENDING;

    @Column(name = "rejection_reason", length = 1000)
    private String rejectionReason;

    /** Ordered placeholder names plus the tail variable. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "variable_names", nullable = false, columnDefinition = "jsonb")
    private List<String> variableNames = new ArrayList<>();

    @Column(name = "submitted_at")
    private LocalDateTime submittedAt;

    @Column(name = "checked_at")
    private LocalDateTime checkedAt;
}
