package com.foremen.dao;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.foremen.dao.model.GdriveImportSectionStatus;
import com.foremen.dao.model.ScriptVersionEntity;
import com.foremen.dao.model.ScriptVersionStatus;

/** FOR-05-04c (Requirements 1.1, 1.2; design B2) — DAO for {@link ScriptVersionEntity}. */
@Repository
public interface ScriptVersionDao extends JpaRepository<ScriptVersionEntity, Long> {

    boolean existsByGroupCode(String groupCode);

    Optional<ScriptVersionEntity> findByGroupCodeAndVersionNo(String groupCode, int versionNo);

    List<ScriptVersionEntity> findByGroupCodeOrderByVersionNoDesc(String groupCode);

    /** Versions of a group in one status, newest version first. */
    List<ScriptVersionEntity> findByGroupCodeAndStatusOrderByVersionNoDesc(String groupCode, ScriptVersionStatus status);

    List<ScriptVersionEntity> findByStatus(ScriptVersionStatus status);

    List<ScriptVersionEntity> findAllByOrderByGroupCodeAscVersionNoAsc();

    /** The highest version number of the group, or {@code null} when it has no version yet. */
    @Query("SELECT MAX(v.versionNo) FROM ScriptVersionEntity v WHERE v.groupCode = :groupCode")
    Integer findMaxVersionNo(@Param("groupCode") String groupCode);

    /**
     * FOR-05-04c (design A4, task 2.1): version ids used by terminal, successful section rows of the
     * project, newest first. Only versions of the given group are returned.
     */
    @Query("SELECT s.scriptVersionId FROM GdriveImportSectionEntity s, GdriveImportJobEntity j, "
            + "ScriptVersionEntity v WHERE s.jobId = j.id AND j.projectId = :projectId "
            + "AND v.id = s.scriptVersionId AND v.groupCode = :groupCode AND s.status IN :statuses "
            + "AND s.finishedAt IS NOT NULL ORDER BY s.finishedAt DESC, s.id DESC")
    List<Long> findLastSuccessfulVersionIds(@Param("projectId") Long projectId,
                                            @Param("groupCode") String groupCode,
                                            @Param("statuses") Collection<GdriveImportSectionStatus> statuses,
                                            Pageable pageable);

    /** FOR-05-04c (Requirement 2.4): one successful attempt. */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE ScriptVersionEntity v SET v.successCount = v.successCount + 1, v.lastSuccessAt = :now "
            + "WHERE v.id = :id")
    int incrementSuccess(@Param("id") Long id, @Param("now") Instant now);

    /** FOR-05-04c (Requirement 2.4): one failed attempt. */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE ScriptVersionEntity v SET v.failureCount = v.failureCount + 1, v.lastFailureAt = :now "
            + "WHERE v.id = :id")
    int incrementFailure(@Param("id") Long id, @Param("now") Instant now);
}
