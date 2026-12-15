package com.foremen.dao.model;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * FOR-05-04b (Requirements 3.2, 3.6, 18.1; design B7) — a Google Drive project import job. Maps
 * {@code gdrive_import_jobs} (changeset {@code 412}). At most one non-terminal job per project
 * (partial unique index). {@code projectId} is a plain id column so the project scope resolves with
 * {@code getProjectIdPath() = "projectId"}.
 */
@Entity
@Table(name = "gdrive_import_jobs")
@Getter
@Setter
@NoArgsConstructor
public class GdriveImportJobEntity extends BaseEntity {

    @Column(name = "project_id", nullable = false)
    private Long projectId;

    @Column(name = "created_by_id", nullable = false)
    private Long createdById;

    @Column(name = "file_id", nullable = false, length = 128)
    private String fileId;

    @Column(name = "file_name", length = 512)
    private String fileName;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 40)
    private GdriveImportStatus status;

    @Column(name = "cancel_requested", nullable = false)
    private boolean cancelRequested = false;

    /** Job-level part of the report and the review, written at the end. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "report", columnDefinition = "jsonb")
    private Map<String, Object> report;

    @Column(name = "failure_code", length = 120)
    private String failureCode;

    @Column(name = "started_at")
    private LocalDateTime startedAt;

    @Column(name = "finished_at")
    private LocalDateTime finishedAt;

    /** FOR-05-04c (changeset 415): job mode; {@code null} is read as the initial import. */
    @Column(name = "mode", length = 40)
    private String mode;

    /** FOR-05-04c (changeset 415): target sections; {@code null} is read as all sections. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "target_sections", columnDefinition = "text[]")
    private String[] targetSections;

    /** The job mode; a {@code null} stored mode is read as {@link GdriveImportMode#INITIAL_IMPORT}. */
    public GdriveImportMode effectiveMode() {
        return GdriveImportMode.fromStored(mode);
    }

    public void setEffectiveMode(GdriveImportMode value) {
        this.mode = value == null ? null : value.name();
    }

    /** The target section codes, or {@code null} meaning all sections (NULL or empty array). */
    public java.util.List<String> targetSectionsOrAll() {
        return targetSections == null || targetSections.length == 0 ? null : java.util.List.of(targetSections);
    }

    @Column(name = "source_file_id", length = 128)
    private String sourceFileId;

    @Column(name = "source_file_name", length = 512)
    private String sourceFileName;

    /**
     * FOR-05-04c (changeset 422, design H): status the import treats the project as, {@code DRAFT} or
     * {@code ACTIVE}; {@code null} on jobs from before the second increment (read as {@code ACTIVE}).
     */
    @Column(name = "import_project_status", length = 20)
    private String importProjectStatus;

    /** FOR-05-04c (changeset 422): who set {@link #importProjectStatus}, {@code AUTO} or {@code USER}. */
    @Column(name = "project_status_source", length = 10)
    private String projectStatusSource;

    /** FOR-05-04c (changeset 422): the signals the status detection found, per group. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "status_signals", columnDefinition = "jsonb")
    private Map<String, Object> statusSignals;

    /** FOR-05-04c (changeset 422, design A24): the job's reference date; {@code null} on legacy rows. */
    @Column(name = "import_reference_date")
    private LocalDate importReferenceDate;

    /** FOR-05-04c (changeset 422): when the job last entered {@code AWAITING_DECISION}. */
    @Column(name = "decision_requested_at")
    private Instant decisionRequestedAt;
}
