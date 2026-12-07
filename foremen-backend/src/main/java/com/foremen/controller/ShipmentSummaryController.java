package com.foremen.controller;

import java.time.LocalDate;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.foremen.config.security.PermissionOperation;
import com.foremen.config.security.PermissionResource;
import com.foremen.controller.model.ShipmentFilter;
import com.foremen.dao.model.ShipmentStatus;
import com.foremen.service.procurement.summary.ShipmentSummaryService;
import com.foremen.service.procurement.summary.ShipmentSummaryService.Summary;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;

/** FOR-11-07b (R4.6, R21.4): {@code GET /api/shipments/summary}; same filters and scope as the shipment list. */
@RestController
@RequestMapping("/api/shipments")
@RequiredArgsConstructor
@PermissionResource("SHIPMENTS")
public class ShipmentSummaryController {

    private final ShipmentSummaryService summaryService;

    @GetMapping("/summary")
    @PermissionOperation("READ")
    @Operation(summary = "Counters of the filtered shipments")
    public ResponseEntity<Summary> summary(
            @RequestParam(required = false) Long projectId,
            @RequestParam(required = false) ShipmentStatus status,
            @RequestParam(required = false) String carrierCode,
            @RequestParam(required = false) Long externalOrderId,
            @RequestParam(required = false) Long positionId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate etaFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate etaTo,
            @RequestParam(required = false) Boolean degraded,
            @RequestParam(required = false) Boolean delayed,
            @RequestParam(required = false) String text,
            Authentication authentication) {
        ShipmentFilter filter = new ShipmentFilter(projectId, status, carrierCode, externalOrderId, positionId,
                etaFrom, etaTo, degraded, delayed, text);
        return ResponseEntity.ok(summaryService.summary(filter, authentication));
    }
}
