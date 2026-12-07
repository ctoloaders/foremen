package com.foremen.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.foremen.config.security.PermissionOperation;
import com.foremen.config.security.PermissionResource;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.procurement.access.ProcurementProjectAccess;
import com.foremen.service.procurement.externalorder.ExternalOrderStatus;
import com.foremen.service.procurement.summary.ExternalOrderSummaryService;
import com.foremen.service.procurement.summary.ExternalOrderSummaryService.Summary;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;

/**
 * FOR-11-07b (R4.5, R21.4): {@code GET /api/external-orders/summary}. Same ABAC and money audience as the list
 * of {@link ExternalOrderController}: ADMIN, MANAGER, BUYER and FINANCIER, anyone else gets 403.
 */
@RestController
@RequestMapping("/api/external-orders")
@RequiredArgsConstructor
@PermissionResource("EXTERNAL_ORDERS")
public class ExternalOrderSummaryController {

    private final ExternalOrderSummaryService summaryService;
    private final ProcurementProjectAccess access;

    @GetMapping("/summary")
    @PermissionOperation("READ")
    @Operation(summary = "Totals of the filtered external orders",
            description = "Takes the list's 'query' plus an optional 'status'.")
    public ResponseEntity<Summary> summary(
            @RequestParam(name = "query", required = false) String query,
            @RequestParam(name = "status", required = false) ExternalOrderStatus status,
            Authentication authentication) {
        if (!access.isMoneyPrivileged(authentication) && !access.isOrderPaymentRole(authentication)) {
            throw new ForemenApiException(HttpStatus.FORBIDDEN, "error.access.denied");
        }
        return ResponseEntity.ok(summaryService.summary(query, status));
    }
}
