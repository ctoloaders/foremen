package com.foremen.service.estimate.materials;

import java.math.BigDecimal;

/**
 * A finishing material row of the estimate that has no chosen concrete product yet (a Placeholder
 * line, FOR-11-06 design 6.2). Read-only; produced by {@link MaterialsListService#placeholders(Long)}
 * from the same kosztorys matrix and the same quantity helpers as the Materials tab, so the quantity
 * rule is not duplicated.
 *
 * @param finishingTypeId the finishing material type id (row identity)
 * @param typeName        the localized type name
 * @param unit            the norm unit code, or {@code null}
 * @param qty             the effective quantity (ceiling for a per-unit basis, identity for a per-room
 *                        basis, whole pieces for the piece unit), summed over all rooms; no reserve
 * @param rangeMin        the lowest copied type price per physical unit, or {@code null}
 * @param rangeMax        the highest copied type price per physical unit, or {@code null}
 * @param pkg             true when the row is folded from {@code appliedFromPackage} lines (FOR-11-08)
 */
public record PlaceholderRowDto(
        Long finishingTypeId,
        String typeName,
        String unit,
        BigDecimal qty,
        BigDecimal rangeMin,
        BigDecimal rangeMax,
        boolean pkg) {

    /** Compatibility constructor for a non-package placeholder row. */
    public PlaceholderRowDto(Long finishingTypeId, String typeName, String unit, BigDecimal qty,
                             BigDecimal rangeMin, BigDecimal rangeMax) {
        this(finishingTypeId, typeName, unit, qty, rangeMin, rangeMax, false);
    }

    /**
     * Stable row key of a placeholder row, {@code "T:" + finishingTypeId}; the package part gets the
     * {@code :PKG} suffix (FOR-11-08 R1.3, bugfix round 1 D2).
     */
    public String sourceKey() {
        return pkg ? "T:" + finishingTypeId + ":PKG" : "T:" + finishingTypeId;
    }
}
