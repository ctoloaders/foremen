package com.foremen.dao.model;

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
 * FOR-05-08 Round 11 item 5: one file in the version chain of a document. Sequence 0 is the
 * original, each completed signature appends the next sequence. The checksum of the original is
 * never rewritten. Project-scoped through {@code document.project.id}.
 */
@Entity
@Table(name = "document_versions")
@Getter
@Setter
@NoArgsConstructor
public class DocumentVersionEntity extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "document_id", nullable = false)
    private SignableDocumentEntity document;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, length = 16)
    private DocumentVersionKind kind;

    @Column(name = "sequence", nullable = false)
    private int sequence;

    @Column(name = "storage_uri", nullable = false, length = 512)
    private String storageUri;

    @Column(name = "sha256", nullable = false, length = 64)
    private String sha256;

    @Column(name = "file_name", length = 255)
    private String fileName;

    @Column(name = "content_type", length = 128)
    private String contentType;

    /** The signature whose completion produced this version; {@code null} for the original. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "signature_id")
    private DocumentSignatureEntity signature;
}
