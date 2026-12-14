package com.foremen.dao.model;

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
}
