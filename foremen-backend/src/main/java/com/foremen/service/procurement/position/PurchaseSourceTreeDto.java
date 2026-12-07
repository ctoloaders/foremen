package com.foremen.service.procurement.position;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * FOR-11-07b (R25): read-only source tree of the "Create purchase" dialog. Work groups in code order,
 * each with its estimate works, the rooms a work is assigned to, and the finishing consumption rows
 * of that work in that room. Nothing here is stored; the tree is derived from the estimate matrix.
 */
public record PurchaseSourceTreeDto(Long projectId, List<Group> groups) {

    /** A work category; {@code needByDate} is the scheduled start of the category, or {@code null}. */
    public record Group(Long workCategoryId, String name, LocalDate needByDate, List<Work> works) {
    }

    public record Work(Long workItemId, String code, String name, String unitName, List<Room> rooms) {
    }

    public record Room(Long roomId, String name, BigDecimal volume, List<Consumption> materials) {
    }

    /**
     * One finishing consumption row ({@code EstimateLineRoomMaterialEntity}). {@code materialId} is set
     * only when the estimate already holds a concrete material; otherwise the row is type-only.
     */
    public record Consumption(Long estimateReferenceId, Long typeId, String typeName, Long materialId,
                              String materialName, BigDecimal quantity, Long unitId, String unitName) {
    }
}
