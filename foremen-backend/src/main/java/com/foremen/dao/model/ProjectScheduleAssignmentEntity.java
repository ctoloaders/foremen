package com.foremen.dao.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * FOR-05-10c — one worker owns one room of one work item on a schedule. The work category is the
 * work item's category and is not stored again. A room is never split between workers.
 */
@Entity
@Table(name = "project_schedule_assignments",
        uniqueConstraints = @UniqueConstraint(
                name = "ux_psa_schedule_workitem_room",
                columnNames = {"schedule_id", "work_item_id", "room_id"}))
@Getter
@Setter
@NoArgsConstructor
public class ProjectScheduleAssignmentEntity extends BaseEntity implements com.foremen.service.gdriveimport.section.ImportTagged {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "schedule_id", nullable = false)
    private ProjectScheduleEntity schedule;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "project_member_id", nullable = false)
    private ProjectMemberEntity projectMember;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "work_item_id", nullable = false)
    private WorkItemEntity workItem;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "room_id", nullable = false)
    private RoomEntity room;

    @Column(name = "start_half_days", nullable = false)
    private Integer startHalfDays;

    @Column(name = "duration_half_days", nullable = false)
    private Integer durationHalfDays;

    /** FOR-05-04c (design A9): the gdrive import job that created this record; plain id, no FK. */
    @jakarta.persistence.Column(name = "import_job_id", updatable = false)
    private Long importJobId;

    /** FOR-05-04c (design A9): the import section code that created this record. */
    @jakarta.persistence.Column(name = "import_section_code", length = 40, updatable = false)
    private String importSectionCode;
}
