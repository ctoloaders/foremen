package com.foremen.controller;

import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.foremen.config.security.PermissionOperation;
import com.foremen.config.security.PermissionResource;
import com.foremen.service.clientpayment.ClientPaymentService;
import com.foremen.service.procurement.proforma.ProformaFromPurchasesService;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;

/**
 * FOR-06-14 (R3.1, R4.1): purchases to a Materials_Draft. Guarded by the proforma resource
 * {@code CLIENT_PAYMENTS} (seeded by FOR-11-06): {@code CREATE} for the write, {@code READ} for the picker.
 * The staff and project-scope checks run in the services. The ids in the paths and bodies are
 * {@code client_proformas} ids; the response also carries the unified {@code paymentId} used by the issue endpoint.
 */
@RestController
@RequestMapping("/api/projects/{projectId}/proformas")
@RequiredArgsConstructor
@PermissionResource("CLIENT_PAYMENTS")
public class ProformaFromPurchasesController {

    private static final String READ = "READ";
    private static final String CREATE = "CREATE";

    private final ProformaFromPurchasesService service;
    private final ClientPaymentService clientPaymentService;

    @GetMapping("/materials-drafts")
    @PermissionOperation(READ)
    @Operation(summary = "The project's draft proformas of construction materials (target picker)")
    public ResponseEntity<List<ProformaFromPurchasesService.DraftSummary>> materialsDrafts(
            @PathVariable Long projectId) {
        clientPaymentService.requireMaterialsWrite();
        return ResponseEntity.ok(service.listMaterialsDrafts(projectId));
    }

    @PostMapping("/from-purchases")
    @PermissionOperation(CREATE)
    @Operation(summary = "Create a draft proforma from purchase lines or add them to an existing draft")
    public ResponseEntity<ProformaFromPurchasesService.Result> fromPurchases(
            @PathVariable Long projectId, @RequestBody ProformaFromPurchasesService.Request request) {
        clientPaymentService.requireMaterialsWrite();
        return ResponseEntity.ok(service.createOrAdd(projectId, request));
    }

    @PutMapping("/{proformaId}/purchases-draft")
    @PermissionOperation(CREATE)
    @Operation(summary = "Save the Materials_Draft editor state: mode, VAT, markup, prices, removed lines")
    public ResponseEntity<ProformaFromPurchasesService.Result> updateDraft(
            @PathVariable Long projectId, @PathVariable Long proformaId,
            @RequestBody ProformaFromPurchasesService.DraftRequest request) {
        clientPaymentService.requireMaterialsWrite();
        return ResponseEntity.ok(service.updateDraft(projectId, proformaId, request));
    }
}
