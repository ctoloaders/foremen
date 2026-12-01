package com.foremen.dao.model;

import java.util.Map;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * FOR-05-14 (Requirements 3.8, 3.9): the pending result of a room re-import. One draft per room; the
 * room itself changes only when the user confirms, a cancel deletes the row. {@code recognized} holds
 * the recognized room as a {@code RoomCreateRequest} document (geometry included). Maps
 * {@code room_reimport_drafts} (changeset 360).
 */
@Entity
@Table(name = "room_reimport_drafts")
@Getter
@Setter
@NoArgsConstructor
public class RoomReimportDraftEntity extends BaseEntity {

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "room_id", nullable = false)
    private RoomEntity room;

    /** The import job the recognition came from (informational, the job may be gone). */
    @Column(name = "job_id")
    private Long jobId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "recognized", nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> recognized;
}
