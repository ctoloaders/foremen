package com.foremen.dao;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.GdriveImportSectionStatus;
import com.foremen.dao.model.GdriveImportStatus;

/**
 * FOR-05-04b (Requirements 3.2, 18.1; design B7) — DAO for {@link GdriveImportJobEntity}. The project
 * scope path is {@code "projectId"}. A project has at most one non-terminal job.
 */
@Repository
public interface GdriveImportJobDao extends AdminDao<GdriveImportJobEntity, Long> {

    /** Project scope path of the entity ({@code getProjectIdPath = "projectId"}). */
    String PROJECT_ID_PATH = "projectId";

    /** The project's non-terminal job, if any (drives the project lock). */
    @Query("SELECT j FROM GdriveImportJobEntity j WHERE j.projectId = :projectId AND j.status IN :active")
    Optional<GdriveImportJobEntity> findActiveByProjectId(@Param("projectId") Long projectId,
                                                          @Param("active") List<GdriveImportStatus> active);

    default Optional<GdriveImportJobEntity> findActiveByProjectId(Long projectId) {
        return findActiveByProjectId(projectId, GdriveImportStatus.ACTIVE);
    }

    /** The project's latest job (any status). */
    Optional<GdriveImportJobEntity> findFirstByProjectIdOrderByIdDesc(Long projectId);

    /**
     * Status-conditional terminal update: moves the job to {@code status} only while it is non-terminal
     * and only when no section is {@code WAITING} or {@code RUNNING}.
     *
     * @return affected rows: 1 for the caller that won, 0 when already terminal or a section is open
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE GdriveImportJobEntity j SET j.status = :status, j.failureCode = :failureCode, "
            + "j.finishedAt = :now WHERE j.id = :id AND j.status IN :active AND NOT EXISTS ("
            + "SELECT 1 FROM GdriveImportSectionEntity s WHERE s.jobId = j.id AND s.status IN :open)")
    int terminateIfAllSectionsTerminal(@Param("id") Long id, @Param("status") GdriveImportStatus status,
                                       @Param("failureCode") String failureCode,
                                       @Param("now") LocalDateTime now,
                                       @Param("active") List<GdriveImportStatus> active,
                                       @Param("open") List<GdriveImportSectionStatus> open);

    /** Moves a {@code QUEUED} job to {@code RUNNING}; 1 when it was queued. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE GdriveImportJobEntity j SET j.status = com.foremen.dao.model.GdriveImportStatus.RUNNING, "
            + "j.startedAt = :now WHERE j.id = :id AND j.status = com.foremen.dao.model.GdriveImportStatus.QUEUED")
    int markRunning(@Param("id") Long id, @Param("now") LocalDateTime now);

    /**
     * FOR-05-04c (Requirement 25.4): {@code AWAITING_DECISION} back to {@code RUNNING} once a decision is
     * resolved; 1 when the job was paused (0 while it is still {@code RUNNING}, terminal or gone).
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE GdriveImportJobEntity j SET j.status = com.foremen.dao.model.GdriveImportStatus.RUNNING "
            + "WHERE j.id = :id AND j.status = com.foremen.dao.model.GdriveImportStatus.AWAITING_DECISION")
    int resumeFromDecision(@Param("id") Long id);

    /**
     * FOR-05-04c (Requirement 24.5, design G3): {@code RUNNING} to {@code AWAITING_DECISION} when a section
     * awaits a decision, no section runs, and a {@code PENDING} decision exists (so an answer given while the
     * section was still pausing never pauses the job). Stamps {@code decision_requested_at}.
     *
     * @return 1 when the job was paused by this call
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE GdriveImportJobEntity j SET j.status = com.foremen.dao.model.GdriveImportStatus.AWAITING_DECISION, "
            + "j.decisionRequestedAt = :now WHERE j.id = :id "
            + "AND j.status = com.foremen.dao.model.GdriveImportStatus.RUNNING "
            + "AND EXISTS (SELECT 1 FROM GdriveImportSectionEntity s WHERE s.jobId = j.id "
            + "AND s.status = com.foremen.dao.model.GdriveImportSectionStatus.AWAITING_DECISION) "
            + "AND NOT EXISTS (SELECT 1 FROM GdriveImportSectionEntity r WHERE r.jobId = j.id "
            + "AND r.status = com.foremen.dao.model.GdriveImportSectionStatus.RUNNING) "
            + "AND EXISTS (SELECT 1 FROM DecisionEntity d WHERE d.jobId = j.id "
            + "AND d.status = com.foremen.dao.model.DecisionStatus.PENDING)")
    int pauseForDecision(@Param("id") Long id, @Param("now") java.time.Instant now);

    /** Ids of jobs that have waited in {@code AWAITING_DECISION} since before {@code cutoff}. */
    @Query("SELECT j.id FROM GdriveImportJobEntity j WHERE j.status = "
            + "com.foremen.dao.model.GdriveImportStatus.AWAITING_DECISION AND j.decisionRequestedAt < :cutoff")
    List<Long> findDecisionTimedOutIds(@Param("cutoff") java.time.Instant cutoff);

    /** Sets the cancel flag of a non-terminal job; 1 when the job was active. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE GdriveImportJobEntity j SET j.cancelRequested = true WHERE j.id = :id AND j.status IN :active")
    int requestCancel(@Param("id") Long id, @Param("active") List<GdriveImportStatus> active);

    /** Ids of non-terminal jobs created before {@code cutoff} (stale jobs). */
    @Query("SELECT j.id FROM GdriveImportJobEntity j WHERE j.status IN :active AND j.createdDate < :cutoff")
    List<Long> findStaleIds(@Param("cutoff") LocalDateTime cutoff,
                            @Param("active") List<GdriveImportStatus> active);
}
