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
import com.foremen.service.procurement.ProjectMaterialAiService.SearchPage;

/**
 * AI product search and import shared by staff and the client. The saved material is project-scoped.
 */
@RestController
@RequestMapping("/api/project-materials/ai")
public class MaterialAiController {

    private final ProjectMaterialAiService service;
    private final PositionApprovalService approvalService;

    public MaterialAiController(ProjectMaterialAiService service, PositionApprovalService approvalService) {
        this.service = service;
        this.approvalService = approvalService;
    }

    @PostMapping("/search")
    @RequiresPermission(resource = "POSITION_APPROVALS", operation = "READ")
    public ResponseEntity<SearchPage> search(@RequestBody SearchRequest request) {
        SearchPage result = service.search(request.query(), request.page() == null ? 0 : request.page());
        // Keep only the last non-empty page of results per position (FOR-11-02 Round 4).
        if (request.positionId() != null && result.hits() != null && !result.hits().isEmpty()) {
            approvalService.saveAnalogSearch(request.positionId(), new AnalogSearchSnapshot(
                    request.query(), java.time.OffsetDateTime.now().toString(),
                    result.hits().stream()
                            .map(h -> new AnalogSearchSnapshot.Hit(h.title(), h.url(), h.snippet(),
                                    h.imageUrl(), h.manufacturer(), h.price(), h.seller()))
                            .toList()));
        }
        return ResponseEntity.ok(result);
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
        return ResponseEntity.ok(service.image(request.url()));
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

    public record ImageRequest(String url) {
    }
}
