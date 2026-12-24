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
 * FOR-05-08 Round 11 item 6: stored result of one content check of an uploaded file against the
 * previous version of its document. Project-scoped through {@code document.project.id}.
 */
@Entity
@Table(name = "document_content_checks")
@Getter
@Setter
@NoArgsConstructor
public class DocumentContentCheckEntity extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "document_id", nullable = false)
    private SignableDocumentEntity document;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "media_id")
    private DocumentMediaEntity media;

    @Enumerated(EnumType.STRING)
    @Column(name = "verdict", nullable = false, length = 16)
    private ContentCheckVerdict verdict;

    @Enumerated(EnumType.STRING)
    @Column(name = "method", nullable = false, length = 16)
    private ContentCheckMethod method;

    @Column(name = "differences", columnDefinition = "TEXT")
    private String differences;

    @Column(name = "model", length = 100)
    private String model;

    @Column(name = "checked_at", nullable = false)
    private LocalDateTime checkedAt;
}
