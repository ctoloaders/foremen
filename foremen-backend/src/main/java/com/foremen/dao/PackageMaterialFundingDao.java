package com.foremen.dao;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.foremen.dao.model.PackageMaterialFundingEntity;

/** FOR-11-08 (R3.4, R3.7, R3.8): DAO of the package material fundings. */
@Repository
public interface PackageMaterialFundingDao extends AdminDao<PackageMaterialFundingEntity, Long> {

    /** Sum of the project's active (not reversed) fundings, gross. */
    @Query("SELECT COALESCE(SUM(f.amountGross), 0) FROM PackageMaterialFundingEntity f "
            + "WHERE f.project.id = :projectId AND f.reversedAt IS NULL")
    BigDecimal sumActiveAmount(@Param("projectId") Long projectId);

    /** The active funding of a position, if any. */
    @Query("SELECT f FROM PackageMaterialFundingEntity f "
            + "WHERE f.position.id = :positionId AND f.reversedAt IS NULL")
    Optional<PackageMaterialFundingEntity> findActiveByPositionId(@Param("positionId") Long positionId);

    /** The active fundings of a project, by id. */
    @Query("SELECT f FROM PackageMaterialFundingEntity f "
            + "WHERE f.project.id = :projectId AND f.reversedAt IS NULL ORDER BY f.id")
    List<PackageMaterialFundingEntity> findActiveByProjectId(@Param("projectId") Long projectId);
}
