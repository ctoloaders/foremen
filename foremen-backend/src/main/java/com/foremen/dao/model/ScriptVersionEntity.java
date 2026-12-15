package com.foremen.dao.model;

import java.time.Instant;
import java.util.Map;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * FOR-05-04c (Requirements 1.1, 1.2; design B2) — one version of a parse script of an import group.
 * Maps {@code gdrive_import_script_versions} (changeset {@code 415}); {@code UNIQUE (group_code, version_no)}.
 * A technical table with its own {@code created_at}, so it does not extend {@link BaseEntity}.
 */
@Entity
@Table(name = "gdrive_import_script_versions")
@Getter
@Setter
@NoArgsConstructor
public class ScriptVersionEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** The {@code ParseGroup} name the script belongs to. */
    @Column(name = "group_code", nullable = false, length = 40)
    private String groupCode;

    @Column(name = "version_no", nullable = false)
    private int versionNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "origin", nullable = false, length = 10)
    private ScriptVersionOrigin origin;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private ScriptVersionStatus status;

    @Column(name = "source", nullable = false, columnDefinition = "text")
    private String source;

    @Column(name = "success_count", nullable = false)
    private int successCount;

    @Column(name = "failure_count", nullable = false)
    private int failureCount;

    @Column(name = "last_success_at")
    private Instant lastSuccessAt;

    @Column(name = "last_failure_at")
    private Instant lastFailureAt;

    @Column(name = "created_by_job_id")
    private Long createdByJobId;

    /** Requirement 1.5: failing version id, failure codes, group, job id of a generated version. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "prompt_context", columnDefinition = "jsonb")
    private Map<String, Object> promptContext;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }
        return id != null && id.equals(((ScriptVersionEntity) o).id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
