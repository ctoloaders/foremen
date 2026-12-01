package com.foremen.dao.model;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * FOR-05-14 (Requirement 5.3): a work the estimator removed for one room after a room change. Room-change
 * recalculation never re-adds the excluded {@code (work item, room)} pair until the exclusion is undone.
 * Keyed by estimate, work item and room (not by line) because a line is dropped once its last room goes.
 * Maps {@code estimate_line_room_exclusions} (changeset 305).
 */
@Entity
@Table(name = "estimate_line_room_exclusions")
@Getter
@Setter
@NoArgsConstructor
public class EstimateLineRoomExclusionEntity extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "estimate_id", nullable = false)
    private EstimateEntity estimate;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "work_item_id", nullable = false)
    private WorkItemEntity workItem;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "room_id", nullable = false)
    private RoomEntity room;
}
