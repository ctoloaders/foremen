package com.foremen.controller;

import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.foremen.config.security.RequiresPermission;
import com.foremen.service.procurement.approval.ClientMaterialChoiceService;
import com.foremen.service.procurement.approval.ClientMaterialChoiceService.ApplyCommand;
import com.foremen.service.procurement.approval.ClientMaterialChoiceService.ApplyResult;
import com.foremen.service.procurement.approval.ClientMaterialChoiceService.Candidate;

/**
 * FOR-05-15 (Requirement 6): the follow-up of an unbound AI material pick on the client approvals page.
 */
@RestController
@RequestMapping("/api/project-materials")
public class ClientMaterialChoiceController {

    private final ClientMaterialChoiceService service;

    public ClientMaterialChoiceController(ClientMaterialChoiceService service) {
        this.service = service;
    }

    /** Rows (before ACTIVE) or positions (ACTIVE) of the same material type that the material can replace. */
    @GetMapping("/{materialId}/replace-candidates")
    @RequiresPermission(resource = "POSITION_APPROVALS", operation = "APPROVE")
    public ResponseEntity<List<Candidate>> candidates(@PathVariable Long materialId) {
        return ResponseEntity.ok(service.candidates(materialId));
    }

    /** {@code {mode: REPLACE | ADD, targetId?, quantity?}}. */
    @PostMapping("/{materialId}/apply")
    @RequiresPermission(resource = "POSITION_APPROVALS", operation = "APPROVE")
    public ResponseEntity<ApplyResult> apply(@PathVariable Long materialId, @RequestBody ApplyCommand command) {
        return ResponseEntity.ok(service.apply(materialId, command));
    }
}
