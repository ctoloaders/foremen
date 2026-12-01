package com.foremen.dao;

import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.foremen.dao.model.RoomReimportDraftEntity;

/** DAO for {@link RoomReimportDraftEntity} (FOR-05-14, Requirement 3.8). */
@Repository
public interface RoomReimportDraftDao extends AdminDao<RoomReimportDraftEntity, Long> {

    @Query("SELECT d FROM RoomReimportDraftEntity d WHERE d.room.id = :roomId")
    Optional<RoomReimportDraftEntity> findByRoomId(@Param("roomId") Long roomId);

    @Modifying
    @Query("DELETE FROM RoomReimportDraftEntity d WHERE d.room.id = :roomId")
    int deleteByRoomId(@Param("roomId") Long roomId);
}
