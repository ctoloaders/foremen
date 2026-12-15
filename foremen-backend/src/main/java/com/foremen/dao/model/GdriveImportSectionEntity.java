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
 * FOR-05-04b (Requirements 21.8, 3.6; design B2, B7) — one section process of an import job. Maps
 * {@code gdrive_import_sections} (changeset {@code 412}); {@code UNIQUE (job_id, code)}.
 */
@Entity
@Table(name = "gdrive_import_sections")
@Getter
@Setter
@NoArgsConstructor
public class GdriveImportSectionEntity extends BaseEntity {

    @Column(name = "job_id", nullable = false)
    private Long jobId;

    /** Section code (PROJECT, ROOMS, ESTIMATE, ...). */
    @Column(name = "code", nullable = false, length = 40)
    private String code;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 40)
    private GdriveImportSectionStatus status = GdriveImportSectionStatus.WAITING;

    @Enumerated(EnumType.STRING)
    @Column(name = "stage", nullable = false, length = 40)
    private GdriveImportSectionStage stage = GdriveImportSectionStage.WAITING;

    /** Unknown ({@code null}) until the parse ends. */
    @Column(name = "total")
    private Integer total;

    @Column(name = "done", nullable = false)
    private int done;

    @Column(name = "succeeded", nullable = false)
    private int succeeded;

    @Column(name = "warned", nullable = false)
    private int warned;

    @Column(name = "skipped", nullable = false)
    private int skipped;

    @Column(name = "failed", nullable = false)
    private int failed;

    @Column(name = "secondary_code", length = 40)
    private String secondaryCode;

    @Column(name = "secondary_done")
    private Integer secondaryDone;

    @Column(name = "secondary_total")
    private Integer secondaryTotal;

    /** {@code SCRIPT} or {@code AI}. */
    @Column(name = "parse_method", length = 10)
    private String parseMethod;

    @Column(name = "failure_code", length = 120)
    private String failureCode;

    /** The section part of the report (validators, checkpoints, lists). */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "part", columnDefinition = "jsonb")
    private Map<String, Object> part;

    @Column(name = "started_at")
    private LocalDateTime startedAt;

    @Column(name = "finished_at")
    private LocalDateTime finishedAt;

    /** FOR-05-04c (changeset 415): the script version that produced the parse. */
    @Column(name = "script_version_id")
    private Long scriptVersionId;

    @Column(name = "attempts_tried")
    private Integer attemptsTried;

    /** The version generated during this section's run, when every stored version failed. */
    @Column(name = "generated_version_id")
    private Long generatedVersionId;

    /** The effective mode of this section when it differs from the job's. */
    @Column(name = "mode_override", length = 40)
    private String modeOverride;

    /** The section's effective mode: its override when set, otherwise the given job mode. */
    public GdriveImportMode effectiveMode(GdriveImportMode jobMode) {
        return modeOverride == null || modeOverride.isBlank()
                ? (jobMode == null ? GdriveImportMode.INITIAL_IMPORT : jobMode)
                : GdriveImportMode.valueOf(modeOverride.trim());
    }
}
