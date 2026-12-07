package com.foremen.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.foremen.config.security.RequiresPermission;
import com.foremen.dao.model.AnalogSearchSnapshot;
import com.foremen.service.procurement.approval.PositionApprovalService;
import com.foremen.service.procurement.ProjectMaterialAiService;
import com.foremen.service.procurement.ProjectMaterialAiService.Imported;
import com.foremen.service.procurement.ProjectMaterialAiService.ProductImage;

/**
 * AI product search and import shared by staff and the client. The saved material is project-scoped.
 */
@RestController
@RequestMapping("/api/project-materials/ai")
public class MaterialAiController {

    private final ProjectMaterialAiService service;
    private final PositionApprovalService approvalService;
    private final com.foremen.service.procurement.AnalogSearchJobs jobs;

    public MaterialAiController(ProjectMaterialAiService service, PositionApprovalService approvalService,
                                com.foremen.service.procurement.AnalogSearchJobs jobs) {
        this.service = service;
        this.approvalService = approvalService;
        this.jobs = jobs;
    }

    /**
     * FOR-11-07b bug-report R2 #15: starts the analog search in the background and answers at once with its first
     * state (RUNNING). Poll {@code GET /last-search?positionId=} (a position's search) or {@code GET /search/{jobId}}
     * (a search without a position) until the status is DONE or FAILED.
     */
    @PostMapping("/search")
    @RequiresPermission(resource = "POSITION_APPROVALS", operation = "READ")
    public ResponseEntity<AnalogSearchSnapshot> search(@RequestBody SearchRequest request) {
        if (request.positionId() != null) {
            approvalService.lastAnalogSearch(request.positionId()); // project access check (404 outside)
        }
        String query = request.query() == null ? "" : request.query().trim();
        return ResponseEntity.ok(jobs.start(query, request.positionId()));
    }

    /** The in-memory state of a search without a position; 404 when unknown or expired. */
    @GetMapping("/search/{jobId}")
    @RequiresPermission(resource = "POSITION_APPROVALS", operation = "READ")
    public ResponseEntity<AnalogSearchSnapshot> searchState(@org.springframework.web.bind.annotation.PathVariable String jobId) {
        AnalogSearchSnapshot snapshot = jobs.find(jobId);
        return snapshot == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(snapshot);
    }

    /** The last stored analog search of a position; 204 when none. */
    @GetMapping("/last-search")
    @RequiresPermission(resource = "POSITION_APPROVALS", operation = "READ")
    public ResponseEntity<AnalogSearchSnapshot> lastSearch(@RequestParam Long positionId) {
        AnalogSearchSnapshot snapshot = approvalService.lastAnalogSearch(positionId);
        return snapshot == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(snapshot);
    }

    @PostMapping("/image")
    @RequiresPermission(resource = "POSITION_APPROVALS", operation = "READ")
    public ResponseEntity<ProductImage> image(@RequestBody ImageRequest request) {
        return ResponseEntity.ok(request.imageUrl() != null && !request.imageUrl().isBlank()
                ? service.imageBytes(request.imageUrl(), request.url()) : service.image(request.url()));
    }

    @PostMapping("/import")
    @RequiresPermission(resource = "POSITION_APPROVALS", operation = "UPDATE")
    public ResponseEntity<Imported> importForStaff(@RequestBody ImportRequest request) {
        return ResponseEntity.ok(service.importUrl(request.projectId(), request.url()));
    }

    @PostMapping("/import-client")
    @RequiresPermission(resource = "POSITION_APPROVALS", operation = "APPROVE")
    public ResponseEntity<Imported> importForClient(@RequestBody ImportRequest request) {
        return ResponseEntity.ok(service.importUrl(request.projectId(), request.url()));
    }

    public record SearchRequest(String query, Integer page, Long positionId) {
    }

    public record ImportRequest(Long projectId, String url) {
    }

    public record ImageRequest(String url, String imageUrl) {
    }
}
