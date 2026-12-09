package com.foremen.dao.model;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * FOR-05-07c (Requirement 16.1): a notification text template, RU and PL. Maps
 * {@code message_templates} (changeset {@code 406}). {@code key} equals the notification type.
 */
@Entity
@Table(name = "message_templates")
@Getter
@Setter
@NoArgsConstructor
public class MessageTemplateEntity extends BaseEntity {

    @Column(name = "key", nullable = false, length = 128, unique = true)
    private String key;

    @Column(name = "text_ru", nullable = false, length = 900)
    private String textRu;

    @Column(name = "text_pl", nullable = false, length = 900)
    private String textPl;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "allowed_params", nullable = false, columnDefinition = "jsonb")
    private List<String> allowedParams = new ArrayList<>();

    @Column(name = "whatsapp_sync", nullable = false)
    private boolean whatsappSync = true;
}
