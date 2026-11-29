package com.foremen.service.procurement.matrix;

import java.math.BigDecimal;

/**
 * A purchase linked to a work category (and optionally a work), shown without a plan percent.
 */
public record WorkLinkedRowDto(
        Long lineId,
        String rawName,
        String workCategoryName,
        String workItemName,
        BigDecimal quantity,
        String unit,
        BigDecimal amount) {
}
