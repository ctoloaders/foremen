package com.foremen.dao;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.foremen.dao.model.GdriveImportSectionEntity;
import com.foremen.dao.model.GdriveImportSectionStage;
import com.foremen.dao.model.GdriveImportSectionStatus;

/** FOR-05-04b (Requirement 21.8; design B2, B7) — DAO for {@link GdriveImportSectionEntity}. */
@Repository
public interface GdriveImportSectionDao extends JpaRepository<GdriveImportSectionEntity, Long> {

    List<GdriveImportSectionEntity> findByJobIdOrderByIdAsc(Long jobId);

    Optional<GdriveImportSectionEntity> findByJobIdAndCode(Long jobId, String code);

    /**
     * Moves every section of the job that is in {@code from} to a terminal {@code status}/{@code stage}
     * (used by cancel and the sweep). Conditional on the current status, so it never touches a section
     * that has already ended.
     *
     * @return affected rows
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE GdriveImportSectionEntity s SET s.status = :status, s.stage = :stage, "
            + "s.failureCode = :failureCode, s.finishedAt = :now WHERE s.jobId = :jobId AND s.status = :from")
    int terminateAll(@Param("jobId") Long jobId, @Param("from") GdriveImportSectionStatus from,
                     @Param("status") GdriveImportSectionStatus status,
                     @Param("stage") GdriveImportSectionStage stage,
                     @Param("failureCode") String failureCode, @Param("now") LocalDateTime now);

    /** WAITING to a terminal status for one section (dependency failed); 1 when it was waiting. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE GdriveImportSectionEntity s SET s.status = :status, s.stage = :stage, "
            + "s.failureCode = :failureCode, s.finishedAt = :now WHERE s.jobId = :jobId AND s.code = :code "
            + "AND s.status = :waiting")
    int endWaiting(@Param("jobId") Long jobId, @Param("code") String code,
                   @Param("waiting") GdriveImportSectionStatus waiting,
                   @Param("status") GdriveImportSectionStatus status,
                   @Param("stage") GdriveImportSectionStage stage,
                   @Param("failureCode") String failureCode, @Param("now") LocalDateTime now);

    /**
     * FOR-05-04c (Requirement 25.4): a section paused for a decision goes back to {@code WAITING}
     * (stage {@code WAITING}) so the coordinator runs it again; 1 when it was awaiting a decision.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE GdriveImportSectionEntity s SET s.status = com.foremen.dao.model.GdriveImportSectionStatus.WAITING, "
            + "s.stage = com.foremen.dao.model.GdriveImportSectionStage.WAITING "
            + "WHERE s.jobId = :jobId AND s.code = :code "
            + "AND s.status = com.foremen.dao.model.GdriveImportSectionStatus.AWAITING_DECISION")
    int resetAwaitingDecision(@Param("jobId") Long jobId, @Param("code") String code);
    /**
     * FOR-05-04c (Requirement 24.2): a running section that raised a decision pauses
     * ({@code RUNNING} to {@code AWAITING_DECISION}, stage {@code AWAITING_DECISION}); counters stay as they are.
     * 1 when it was running.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE GdriveImportSectionEntity s SET s.status = com.foremen.dao.model.GdriveImportSectionStatus.AWAITING_DECISION, "
            + "s.stage = com.foremen.dao.model.GdriveImportSectionStage.AWAITING_DECISION "
            + "WHERE s.jobId = :jobId AND s.code = :code "
            + "AND s.status = com.foremen.dao.model.GdriveImportSectionStatus.RUNNING")
    int markAwaitingDecision(@Param("jobId") Long jobId, @Param("code") String code);

    /** WAITING to RUNNING with the given stage; 1 when the section was waiting. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE GdriveImportSectionEntity s SET s.status = :running, s.stage = :stage, s.startedAt = :now "
            + "WHERE s.jobId = :jobId AND s.code = :code AND s.status = :waiting")
    int startWaiting(@Param("jobId") Long jobId, @Param("code") String code,
                     @Param("waiting") GdriveImportSectionStatus waiting,
                     @Param("running") GdriveImportSectionStatus running,
                     @Param("stage") GdriveImportSectionStage stage, @Param("now") LocalDateTime now);

    /** Moves a running section to a stage; 1 when it was running. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE GdriveImportSectionEntity s SET s.stage = :stage WHERE s.jobId = :jobId AND s.code = :code "
            + "AND s.status = :running")
    int updateStage(@Param("jobId") Long jobId, @Param("code") String code,
                    @Param("running") GdriveImportSectionStatus running,
                    @Param("stage") GdriveImportSectionStage stage);

    /** Writes the counters of a running section. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE GdriveImportSectionEntity s SET s.total = :total, s.done = :done, s.succeeded = :succeeded, "
            + "s.warned = :warned, s.skipped = :skipped, s.failed = :failed, s.secondaryCode = :secondaryCode, "
            + "s.secondaryDone = :secondaryDone, s.secondaryTotal = :secondaryTotal "
            + "WHERE s.jobId = :jobId AND s.code = :code AND s.status = :running")
    int updateCounters(@Param("jobId") Long jobId, @Param("code") String code,
                       @Param("running") GdriveImportSectionStatus running, @Param("total") Integer total,
                       @Param("done") int done, @Param("succeeded") int succeeded, @Param("warned") int warned,
                       @Param("skipped") int skipped, @Param("failed") int failed,
                       @Param("secondaryCode") String secondaryCode,
                       @Param("secondaryDone") Integer secondaryDone,
                       @Param("secondaryTotal") Integer secondaryTotal);

    /**
     * FOR-05-04c (Requirement 14.3): the distinct section codes of the project that have a row in one of
     * {@code statuses} in any of the project's import jobs.
     */
    @Query("SELECT DISTINCT s.code FROM GdriveImportSectionEntity s, GdriveImportJobEntity j "
            + "WHERE s.jobId = j.id AND j.projectId = :projectId AND s.status IN :statuses")
    List<String> findCodesByProjectIdAndStatusIn(@Param("projectId") Long projectId,
                                                 @Param("statuses") java.util.Collection<GdriveImportSectionStatus> statuses);

    /** FOR-05-04c: writes the script version columns of a running section. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE GdriveImportSectionEntity s SET s.scriptVersionId = :versionId, "
            + "s.attemptsTried = :attemptsTried, s.generatedVersionId = :generatedVersionId "
            + "WHERE s.jobId = :jobId AND s.code = :code AND s.status = :running")
    int updateScriptVersion(@Param("jobId") Long jobId, @Param("code") String code,
                            @Param("running") GdriveImportSectionStatus running,
                            @Param("versionId") Long versionId, @Param("attemptsTried") Integer attemptsTried,
                            @Param("generatedVersionId") Long generatedVersionId);

    /** Ends a running section; 1 when it was running. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE GdriveImportSectionEntity s SET s.status = :status, s.stage = :stage, "
            + "s.failureCode = :failureCode, s.parseMethod = :parseMethod, s.finishedAt = :now "
            + "WHERE s.jobId = :jobId AND s.code = :code AND s.status = :running")
    int finishRunning(@Param("jobId") Long jobId, @Param("code") String code,
                      @Param("running") GdriveImportSectionStatus running,
                      @Param("status") GdriveImportSectionStatus status,
                      @Param("stage") GdriveImportSectionStage stage,
                      @Param("failureCode") String failureCode, @Param("parseMethod") String parseMethod,
                      @Param("now") LocalDateTime now);
}
