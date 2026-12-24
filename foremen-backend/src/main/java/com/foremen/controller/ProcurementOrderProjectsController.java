package com.foremen.controller;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.foremen.config.security.RequiresPermission;
import com.foremen.controller.model.ProcurementProjectDto;
import com.foremen.service.procurement.access.ProcurementProjectLookupService;

import lombok.RequiredArgsConstructor;

/**
 * FOR-11-07b (R2.3, R2.5): the same project lookup as {@code GET /api/procurement/projects}, guarded by
 * {@code EXTERNAL_ORDERS}/READ. The FINANCIER holds no {@code PURCHASE_POSITIONS} grant but works on the
 * Proformas and Supplies tabs and the delivery board, which need the project selector and project names.
 * The lookup applies the caller's procurement scope (BUYER and FINANCIER: every active project).
 */
@RestController
@RequestMapping("/api/procurement")
@RequiredArgsConstructor
public class ProcurementOrderProjectsController {

    private final ProcurementProjectLookupService lookupService;

    @GetMapping("/order-projects")
    @RequiresPermission(resource = "EXTERNAL_ORDERS", operation = "READ")
    public List<ProcurementProjectDto> projects() {
        return lookupService.projectsForCaller().stream()
                .map(p -> new ProcurementProjectDto(p.id(), p.name(), p.address(), p.status(),
                        p.saleVatRateId(), p.saleVatPercent()))
                .toList();
    }
}
