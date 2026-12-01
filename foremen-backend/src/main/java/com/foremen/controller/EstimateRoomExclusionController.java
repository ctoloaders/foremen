package com.foremen.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.foremen.config.security.PermissionResource;
import com.foremen.config.security.RequiresPermission;
import com.foremen.service.estimate.EstimateRoomExclusionService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;

/**
 * FOR-05-14 (Requirement 5): removal of works that appeared after a room change, undo, and the
 * acknowledgement of the "changed by room update" mark. Guarded by the existing {@code ESTIMATE} resource.
 */
@RestController
@RequestMapping("/api/estimates/project/{projectId}/room-exclusions")
@RequiredArgsConstructor
@PermissionResource("ESTIMATE")
public class EstimateRoomExclusionController {

    private static final String ESTIMATE_RESOURCE = "ESTIMATE";

    private final EstimateRoomExclusionService exclusionService;

    /** Request body naming a work and, unless the whole line is meant, one room. */
    public record ExclusionRequest(@NotNull Long workItemId, Long roomId) {
    }

    /** Request body of the acknowledgement; a {@code null} work item clears every mark. */
    public record AcknowledgeRequest(Long workItemId) {
    }

    @GetMapping
    @RequiresPermission(resource = ESTIMATE_RESOURCE, operation = "READ")
    public ResponseEntity<EstimateRoomExclusionService.State> state(@PathVariable Long projectId) {
        return ResponseEntity.ok(exclusionService.state(projectId));
    }

    /** Removes one work for a room ({@code roomId} given) or the whole line ({@code roomId} omitted). */
    @PostMapping
    @RequiresPermission(resource = ESTIMATE_RESOURCE, operation = "UPDATE")
    public ResponseEntity<EstimateRoomExclusionService.State> exclude(
            @PathVariable Long projectId, @Valid @RequestBody ExclusionRequest request) {
        if (request.roomId() == null) {
            exclusionService.excludeLine(projectId, request.workItemId());
        } else {
            exclusionService.exclude(projectId, request.workItemId(), request.roomId());
        }
        return ResponseEntity.ok(exclusionService.state(projectId));
    }

    /** Undoes an exclusion: the work comes back to the room. */
    @DeleteMapping("/work/{workItemId}/room/{roomId}")
    @RequiresPermission(resource = ESTIMATE_RESOURCE, operation = "UPDATE")
    public ResponseEntity<EstimateRoomExclusionService.State> undo(
            @PathVariable Long projectId, @PathVariable Long workItemId, @PathVariable Long roomId) {
        exclusionService.undo(projectId, workItemId, roomId);
        return ResponseEntity.ok(exclusionService.state(projectId));
    }

    @PostMapping("/acknowledge")
    @RequiresPermission(resource = ESTIMATE_RESOURCE, operation = "UPDATE")
    public ResponseEntity<EstimateRoomExclusionService.State> acknowledge(
            @PathVariable Long projectId, @RequestBody AcknowledgeRequest request) {
        exclusionService.acknowledge(projectId, request.workItemId());
        return ResponseEntity.ok(exclusionService.state(projectId));
    }
}
