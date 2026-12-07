package com.foremen.controller;

import java.util.Set;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.foremen.config.security.PermissionOperation;
import com.foremen.config.security.PermissionResource;
import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.SourcingPath;
import com.foremen.service.procurement.planner.PlannerFilter;
import com.foremen.service.procurement.planner.PlannerFilter.BuyerMode;
import com.foremen.service.procurement.planner.PlannerSummaryService;
import com.foremen.service.procurement.planner.PlannerSummaryService.Stage;
import com.foremen.service.procurement.planner.PlannerSummaryService.Summary;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import lombok.RequiredArgsConstructor;

/**
 * FOR-11-07b (R4.2, R5.2, R21.4): {@code GET /api/purchase-positions/planner/summary}. A separate class under
 * {@code PURCHASE_POSITIONS} READ; the literal path wins over {@code /{id}}. Takes the planner filter
 * parameters plus {@code stage}.
 */
@RestController
@RequestMapping("/api/purchase-positions")
@RequiredArgsConstructor
@PermissionResource("PURCHASE_POSITIONS")
public class PurchasePlannerSummaryController {

    private final PlannerSummaryService summaryService;

    @GetMapping("/planner/summary")
    @PermissionOperation("READ")
    @Operation(summary = "Planner quick-set counters and Purchases KPIs",
            description = "Same filters and scope as /planner. 'stageCounts' ignores 'stage' (counts per quick set "
                    + "over the other filters); positions, waitingForAction, readyForProforma and delayed "
                    + "are restricted to 'stage'.")
    public ResponseEntity<Summary> summary(
            @RequestParam(name = "projectId", required = false) Long projectId,
            @RequestParam(name = "status", required = false) Set<PositionStatus> status,
            @RequestParam(name = "sourcingPath", required = false) SourcingPath sourcingPath,
            @RequestParam(name = "requestId", required = false) Long requestId,
            @RequestParam(name = "noRequest", required = false, defaultValue = "false") boolean noRequest,
            @RequestParam(name = "buyer", required = false) BuyerMode buyer,
            @RequestParam(name = "slice", required = false) String slice,
            @RequestParam(name = "urgent", required = false, defaultValue = "false") boolean urgent,
            @RequestParam(name = "q", required = false) String q,
            @RequestParam(name = "hideDelivered", required = false, defaultValue = "false") boolean hideDelivered,
            @RequestParam(name = "proformaId", required = false) Long proformaId,
            @RequestParam(name = "externalOrderId", required = false) Long externalOrderId,
            @RequestParam(name = "noProforma", required = false, defaultValue = "false") boolean noProforma,
            @RequestParam(name = "noExternalOrder", required = false, defaultValue = "false") boolean noExternalOrder,
            @RequestParam(name = "positionId", required = false) Long positionId,
            @Parameter(description = "ALL (default), REQUIREMENT, APPROVAL, PROFORMA, PURCHASE, DELIVERY, RECEIPT")
            @RequestParam(name = "stage", required = false) String stage,
            Authentication authentication) {
        PlannerFilter filter = new PlannerFilter(projectId, status, sourcingPath, requestId, noRequest,
                buyer == null ? BuyerMode.ALL : buyer, PurchasePlannerController.parseSlice(slice), urgent, q,
                hideDelivered, proformaId, externalOrderId, noProforma, noExternalOrder, positionId);
        return ResponseEntity.ok(summaryService.summary(filter, Stage.parse(stage), authentication));
    }
}
