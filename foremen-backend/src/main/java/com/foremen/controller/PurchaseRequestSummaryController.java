package com.foremen.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.foremen.config.security.PermissionOperation;
import com.foremen.config.security.PermissionResource;
import com.foremen.service.procurement.summary.PurchaseRequestSummaryService;
import com.foremen.service.procurement.summary.PurchaseRequestSummaryService.Summary;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;

/** FOR-11-07b (R4.4, R21.4): {@code GET /api/purchase-requests/summary}; same filters and ABAC as the list. */
@RestController
@RequestMapping("/api/purchase-requests")
@RequiredArgsConstructor
@PermissionResource("PURCHASE_REQUESTS")
public class PurchaseRequestSummaryController {

    private final PurchaseRequestSummaryService summaryService;

    @GetMapping("/summary")
    @PermissionOperation("READ")
    @Operation(summary = "Totals of the filtered purchase requests",
            description = "Takes the list's 'query' and 'hideDelivered'. Money fields are null for callers other "
                    + "than ADMIN, MANAGER and BUYER.")
    public ResponseEntity<Summary> summary(
            @RequestParam(name = "query", required = false) String query,
            @RequestParam(name = "hideDelivered", required = false, defaultValue = "false") boolean hideDelivered,
            Authentication authentication) {
        return ResponseEntity.ok(summaryService.summary(query, authentication));
    }
}
