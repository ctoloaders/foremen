package com.foremen.dao;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.foremen.dao.model.DecisionEntity;
import com.foremen.dao.model.DecisionStatus;

/**
 * FOR-05-04c (Requirements 24.8, 25.1; design G2, G3) — DAO for {@link DecisionEntity}
 * ({@code gdrive_import_decisions}). A technical table: no ABAC resource and no project-scope path; callers
 * reach it through the job id.
 */
@Repository
public interface DecisionDao extends JpaRepository<DecisionEntity, Long> {

    /** Every decision of a job, oldest first. */
    List<DecisionEntity> findByJobIdOrderByIdAsc(Long jobId);

    /** The job's decisions in one status, oldest first. */
    List<DecisionEntity> findByJobIdAndStatusOrderByIdAsc(Long jobId, DecisionStatus status);

    /**
     * Status-conditional answer (Requirement 25.3): {@code PENDING} to {@code RESOLVED} exactly once.
     *
     * @return 1 for the caller that won, 0 when the decision is no longer {@code PENDING}
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE DecisionEntity d SET d.status = com.foremen.dao.model.DecisionStatus.RESOLVED, "
            + "d.chosenCode = :code, d.chosenValue = :value, d.resolvedById = :userId, "
            + "d.resolutionMethod = :method, d.resolvedAt = :now "
            + "WHERE d.id = :id AND d.status = com.foremen.dao.model.DecisionStatus.PENDING")
    int resolvePending(@Param("id") Long id, @Param("code") String code, @Param("value") BigDecimal value,
                       @Param("userId") Long userId, @Param("method") String method,
                       @Param("now") Instant now);

    /** {@code PENDING} decisions of a job to {@code EXPIRED} (cancel, timeout); returns the rows changed. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE DecisionEntity d SET d.status = com.foremen.dao.model.DecisionStatus.EXPIRED, "
            + "d.resolvedAt = :now WHERE d.jobId = :jobId "
            + "AND d.status = com.foremen.dao.model.DecisionStatus.PENDING")
    int expirePending(@Param("jobId") Long jobId, @Param("now") Instant now);

    /** The decision of a job and code in one status (one {@code PENDING} at most, by the unique index). */
    Optional<DecisionEntity> findFirstByJobIdAndDecisionCodeAndStatusOrderByIdDesc(Long jobId, String decisionCode,
                                                                                   DecisionStatus status);
}
