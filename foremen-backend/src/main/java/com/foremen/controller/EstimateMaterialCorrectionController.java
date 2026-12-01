package com.foremen.controller;

import java.math.BigDecimal;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.foremen.config.security.PermissionResource;
import com.foremen.config.security.RequiresPermission;
import com.foremen.dao.model.ConsumptionBranch;
import com.foremen.service.estimate.EstimateAssignmentService;
import com.foremen.service.estimate.matrix.EstimateMatrixDto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;

/**
 * FOR-05-14 (Requirement 6): correction of material quantities on the work x room level. The same
 * permission as editing the estimate ({@code ESTIMATE} UPDATE) applies; no other approver is needed (6.3).
 * Confirmation is a frontend dialog. Every endpoint writes immediately and returns the refreshed matrix.
 *
 * <p>{@code workItemId == null} in a request selects the whole room (room-wide delete, 6.2).
 */
@RestController
@RequestMapping("/api/estimates/project/{projectId}/material-corrections")
@RequiredArgsConstructor
@PermissionResource("ESTIMATE")
public class EstimateMaterialCorrectionController {

    private static final String ESTIMATE_RESOURCE = "ESTIMATE";
    private static final String UPDATE_OPERATION = "UPDATE";

    private final EstimateAssignmentService estimateAssignmentService;

    /** Identifies a material in a cell ({@code workItemId} set) or in a whole room ({@code workItemId} null). */
    public record MaterialRef(
            Long workItemId,
            @NotNull Long roomId,
            @NotNull ConsumptionBranch branch,
            @NotNull Long typeId) {
    }

    /** A material reference with a quantity ({@code quantity} is optional for restore). */
    public record MaterialQuantityRequest(
            Long workItemId,
            @NotNull Long roomId,
            @NotNull ConsumptionBranch branch,
            @NotNull Long typeId,
            BigDecimal quantity) {
    }

    @PostMapping("/quantity")
    @RequiresPermission(resource = ESTIMATE_RESOURCE, operation = UPDATE_OPERATION)
    public ResponseEntity<EstimateMatrixDto> changeQuantity(
            @PathVariable Long projectId, @Valid @RequestBody MaterialQuantityRequest request) {
        estimateAssignmentService.changeMaterialQuantity(
                projectId, request.workItemId(), request.roomId(), request.branch(), request.typeId(),
                request.quantity());
        return ResponseEntity.ok(estimateAssignmentService.getMatrix(projectId, true));
    }

    @PostMapping("/delete")
    @RequiresPermission(resource = ESTIMATE_RESOURCE, operation = UPDATE_OPERATION)
    public ResponseEntity<EstimateMatrixDto> delete(
            @PathVariable Long projectId, @Valid @RequestBody MaterialRef request) {
        estimateAssignmentService.deleteMaterial(
                projectId, request.workItemId(), request.roomId(), request.branch(), request.typeId());
        return ResponseEntity.ok(estimateAssignmentService.getMatrix(projectId, true));
    }

    @PostMapping("/restore")
    @RequiresPermission(resource = ESTIMATE_RESOURCE, operation = UPDATE_OPERATION)
    public ResponseEntity<EstimateMatrixDto> restore(
            @PathVariable Long projectId, @Valid @RequestBody MaterialQuantityRequest request) {
        estimateAssignmentService.restoreMaterial(
                projectId, request.workItemId(), request.roomId(), request.branch(), request.typeId(),
                request.quantity());
        return ResponseEntity.ok(estimateAssignmentService.getMatrix(projectId, true));
    }

    @PostMapping("/clear-manual")
    @RequiresPermission(resource = ESTIMATE_RESOURCE, operation = UPDATE_OPERATION)
    public ResponseEntity<EstimateMatrixDto> clearManual(
            @PathVariable Long projectId, @Valid @RequestBody MaterialRef request) {
        estimateAssignmentService.clearManualQuantity(
                projectId, request.workItemId(), request.roomId(), request.branch(), request.typeId());
        return ResponseEntity.ok(estimateAssignmentService.getMatrix(projectId, true));
    }
}
