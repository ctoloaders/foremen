package com.foremen.dao;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.foremen.dao.model.ProjectScheduleAssignmentEntity;

@Repository
public interface ProjectScheduleAssignmentDao extends AdminDao<ProjectScheduleAssignmentEntity, Long> {

    @Query("""
            select a from ProjectScheduleAssignmentEntity a
            join fetch a.projectMember m
            join fetch m.user
            join fetch a.workItem
            join fetch a.room
            where a.schedule.id = :scheduleId
            """)
    List<ProjectScheduleAssignmentEntity> findByScheduleId(@Param("scheduleId") Long scheduleId);

    @Query("""
            select a from ProjectScheduleAssignmentEntity a
            where a.schedule.id = :scheduleId
              and a.workItem.id = :workItemId
              and a.room.id = :roomId
            """)
    Optional<ProjectScheduleAssignmentEntity> findCell(@Param("scheduleId") Long scheduleId,
                                                       @Param("workItemId") Long workItemId,
                                                       @Param("roomId") Long roomId);

    /**
     * Room assignments on adopted schedules: {@code [userId, projectStart, startHalfDays, durationHalfDays]}.
     */
    @Query("""
            select pm.user.id, p.startDate, a.startHalfDays, a.durationHalfDays
            from ProjectScheduleAssignmentEntity a
            join a.projectMember pm
            join a.schedule s
            join s.project p
            where pm.user.id in :userIds and s.assignmentsAdopted = true
            """)
    List<Object[]> adoptedWindows(@Param("userIds") Collection<Long> userIds);
}
