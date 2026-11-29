package com.foremen.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.foremen.config.security.RequiresPermission;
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

    public MaterialAiController(ProjectMaterialAiService service) {
        this.service = service;
    }

    @PostMapping("/search")
    @RequiresPermission(resource = "POSITION_APPROVALS", operation = "READ")
    public ResponseEntity<SearchPage> search(@RequestBody SearchRequest request) {
        return ResponseEntity.ok(service.search(request.query(), request.page() == null ? 0 : request.page()));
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

    public record SearchRequest(String query, Integer page) {
    }

    public record ImportRequest(Long projectId, String url) {
    }

    public record ImageRequest(String url) {
    }
}
