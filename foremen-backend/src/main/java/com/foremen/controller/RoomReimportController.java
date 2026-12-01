package com.foremen.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.foremen.config.security.PermissionResource;
import com.foremen.config.security.RequiresPermission;
import com.foremen.controller.model.RoomsImportStartResponse;
import com.foremen.controller.model.RoomsSaveResponse;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.estimate.recalc.EstimateImpact;
import com.foremen.service.estimate.recalc.RoomsSaveService;
import com.foremen.service.roomsimport.RoomReimportService;
import com.foremen.service.roomsimport.RoomsImportAccessGuard;
import com.foremen.service.roomsimport.RoomsImportService;

import lombok.RequiredArgsConstructor;

/**
 * FOR-05-14 (Requirements 3.7 to 3.10) — re-import of an existing room, rooted at
 * {@code /api/rooms/{roomId}/reimport}.
 *
 * <ul>
 *   <li>{@code POST} multipart {@code file} (optional, the room's source crop is used when absent) and
 *       {@code prompt} (optional): starts the single-room recognition, {@code 202 {jobId,status}}; poll the
 *       job through {@code /api/rooms/autoimport/{jobId}}.</li>
 *   <li>{@code PUT /draft {jobId}}: keeps the completed job's room as the room's pending draft.</li>
 *   <li>{@code GET /draft}: before/after comparison per field and geometry.</li>
 *   <li>{@code POST /draft/apply?force=} {@code {fields:[...]}}: applies the chosen fields. Without
 *       {@code force} a save that changes the estimate answers {@code 409 error.estimate.recalc.conflict}
 *       listing the changes and persists nothing; re-send with {@code force=true} after approval.</li>
 *   <li>{@code DELETE /draft}: cancel, the room stays unchanged.</li>
 * </ul>
 *
 * <p>ABAC: class {@code @PermissionResource("ROOMS")}; every handler declares its own
 * {@code @RequiresPermission} (UPDATE, READ for the comparison) and verifies project access (404 outside scope).
 */
@RestController
@RequestMapping("/api/rooms/{roomId}/reimport")
@RequiredArgsConstructor
@PermissionResource("ROOMS")
public class RoomReimportController {

    private static final String RESOURCE = "ROOMS";

    private final RoomReimportService service;
    private final RoomsImportAccessGuard accessGuard;

    /** Body of {@code PUT /draft}. */
    public record CaptureRequest(Long jobId) {
    }

    /** Body of {@code POST /draft/apply}: the field ids to take from the recognized room. */
    public record ApplyRequest(java.util.List<String> fields) {
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @RequiresPermission(resource = RESOURCE, operation = "UPDATE")
    public ResponseEntity<RoomsImportStartResponse> start(
            @PathVariable Long roomId,
            @RequestParam(value = "prompt", required = false) String prompt,
            @RequestPart(value = "file", required = false) MultipartFile file) {
        accessGuard.assertProjectAccess(service.projectIdOf(roomId));
        Long userId = RoomsImportAccessGuard.currentUserId();
        if (userId == null) {
            throw new ForemenApiException(HttpStatus.FORBIDDEN, "error.access.denied");
        }
        RoomsImportService.StartResult started = service.start(roomId, userId, prompt, file);
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(new RoomsImportStartResponse(started.jobId(), started.status()));
    }

    @PutMapping("/draft")
    @RequiresPermission(resource = RESOURCE, operation = "UPDATE")
    public ResponseEntity<RoomReimportService.DraftView> capture(
            @PathVariable Long roomId, @RequestBody CaptureRequest request) {
        accessGuard.assertProjectAccess(service.projectIdOf(roomId));
        return ResponseEntity.ok(service.captureDraft(roomId, request == null ? null : request.jobId()));
    }

    @GetMapping("/draft")
    @RequiresPermission(resource = RESOURCE, operation = "READ")
    public ResponseEntity<RoomReimportService.DraftView> draft(@PathVariable Long roomId) {
        accessGuard.assertProjectAccess(service.projectIdOf(roomId));
        return ResponseEntity.ok(service.view(roomId));
    }

    @PostMapping("/draft/apply")
    @RequiresPermission(resource = RESOURCE, operation = "UPDATE")
    public ResponseEntity<RoomsSaveResponse> apply(
            @PathVariable Long roomId,
            @RequestParam(name = "force", defaultValue = "false") boolean force,
            @RequestBody ApplyRequest request) {
        accessGuard.assertProjectAccess(service.projectIdOf(roomId));
        RoomsSaveService.Result result = service.apply(roomId, request == null ? null : request.fields(), force);
        EstimateImpact impact = result.estimateImpact();
        return ResponseEntity.ok(new RoomsSaveResponse(
                result.created(),
                result.updated(),
                result.deleted(),
                !impact.isEmpty(),
                impact.changes().size(),
                impact.totalNetBefore(),
                impact.totalNetAfter(),
                result.skippedMedia(),
                result.skippedImportRefs()));
    }

    @DeleteMapping("/draft")
    @RequiresPermission(resource = RESOURCE, operation = "UPDATE")
    public ResponseEntity<Void> discard(@PathVariable Long roomId) {
        accessGuard.assertProjectAccess(service.projectIdOf(roomId));
        service.discard(roomId);
        return ResponseEntity.noContent().build();
    }
}
