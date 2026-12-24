package com.foremen.controller.model;

import com.foremen.dao.model.ProjectStatus;

/**
 * FOR-11-00 (R9.8): one row of {@code GET /api/procurement/projects}. {@code saleVatRateId} / {@code saleVatPercent}
 * (FOR-11-00 bug-report Round 2 #1): the VAT of the project, the default sale VAT of its positions; the percent is 8
 * when the project has none.
 */
public record ProcurementProjectDto(Long id, String name, String address, ProjectStatus status,
                                    Long saleVatRateId, java.math.BigDecimal saleVatPercent) {

    public ProcurementProjectDto(Long id, String name, String address, ProjectStatus status) {
        this(id, name, address, status, null, null);
    }
}
