package com.foremen.dao;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.foremen.dao.model.EstimateLineRoomExclusionEntity;

/** DAO for {@link EstimateLineRoomExclusionEntity} (FOR-05-14, Requirement 5). */
@Repository
public interface EstimateLineRoomExclusionDao extends AdminDao<EstimateLineRoomExclusionEntity, Long> {

    @Query("SELECT x FROM EstimateLineRoomExclusionEntity x "
            + "JOIN FETCH x.workItem JOIN FETCH x.room WHERE x.estimate.id = :estimateId")
    List<EstimateLineRoomExclusionEntity> findByEstimateId(@Param("estimateId") Long estimateId);

    @Query("SELECT x FROM EstimateLineRoomExclusionEntity x "
            + "WHERE x.estimate.id = :estimateId AND x.workItem.id = :workItemId AND x.room.id = :roomId")
    Optional<EstimateLineRoomExclusionEntity> findOne(
            @Param("estimateId") Long estimateId, @Param("workItemId") Long workItemId,
            @Param("roomId") Long roomId);
}
