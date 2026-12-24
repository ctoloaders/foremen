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
import com.foremen.exception.ForemenApiException;
import com.foremen.service.procurement.access.ProcurementProjectAccess;
import com.foremen.service.procurement.approval.PositionApprovalService;
import com.foremen.service.procurement.position.PositionAudienceResolver;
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
    private final ProcurementProjectAccess projectAccess;
    private final PositionAudienceResolver audienceResolver;

    public MaterialAiController(ProjectMaterialAiService service, PositionApprovalService approvalService,
                                com.foremen.service.procurement.AnalogSearchJobs jobs,
                                ProcurementProjectAccess projectAccess,
                                PositionAudienceResolver audienceResolver) {
        this.audienceResolver = audienceResolver;
        this.service = service;
        this.approvalService = approvalService;
        this.jobs = jobs;
        this.projectAccess = projectAccess;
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
            approvalService.lastAnalogSearch(request.positionId(), false); // project access check (404 outside)
        }
        String query = request.query() == null ? "" : request.query().trim();
        // FOR-11-02 Round 8 #5: the client's search and the staff search are stored and run apart.
        return ResponseEntity.ok(jobs.start(query, request.positionId(), side()));
    }

    /** The in-memory state of a search without a position; 404 when unknown or expired. */
    @GetMapping("/search/{jobId}")
    @RequiresPermission(resource = "POSITION_APPROVALS", operation = "READ")
    public ResponseEntity<AnalogSearchSnapshot> searchState(@org.springframework.web.bind.annotation.PathVariable String jobId) {
        AnalogSearchSnapshot snapshot = jobs.find(jobId);
        return snapshot == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(snapshot);
    }

    private com.foremen.service.procurement.AnalogSearchJobs.Side side() {
        return audienceResolver.isStaffFull() ? com.foremen.service.procurement.AnalogSearchJobs.Side.STAFF
                : com.foremen.service.procurement.AnalogSearchJobs.Side.CLIENT;
    }

    /**
     * The last stored analog search of a position the caller may see; 204 when none. A client gets the client's own
     * search only; staff get the newer of the client's and the staff search (FOR-11-02 Round 8 #5).
     */
    @GetMapping("/last-search")
    @RequiresPermission(resource = "POSITION_APPROVALS", operation = "READ")
    public ResponseEntity<AnalogSearchSnapshot> lastSearch(@RequestParam Long positionId) {
        AnalogSearchSnapshot snapshot = approvalService.lastAnalogSearch(positionId, audienceResolver.isStaffFull());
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
        assertProjectAccess(request.projectId());
        return ResponseEntity.ok(service.importUrl(request.projectId(), request.url()));
    }

    /**
     * FOR-11-07b bug-report R6 #26: a product file (screenshot, photo, PDF, text, office document, saved page) instead
     * of a link the server cannot open.
     */
    @PostMapping(value = "/import-file", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    @RequiresPermission(resource = "POSITION_APPROVALS", operation = "UPDATE")
    public ResponseEntity<Imported> importFile(@RequestParam Long projectId,
                                               @RequestParam("file") org.springframework.web.multipart.MultipartFile file,
                                               @RequestParam(required = false) String url) throws java.io.IOException {
        return ResponseEntity.ok(service.importFile(projectId, file.getOriginalFilename(), file.getContentType(),
                file.getBytes(), url));
    }

    /** FOR-11-07b bug-report R6 #26: the page the bookmarklet sent from the user's own browser. */
    @PostMapping("/import-page")
    @RequiresPermission(resource = "POSITION_APPROVALS", operation = "UPDATE")
    public ResponseEntity<Imported> importPage(@RequestBody PageRequest request) {
        return ResponseEntity.ok(service.importPage(request.projectId(), request.url(), request.html()));
    }

    /**
     * FOR-11-02 R7 #1: the client's counterparts of {@code /import-file}, {@code /import-page} and the typed-fields
     * import. The client holds {@code APPROVE}, not {@code UPDATE}, so these check the project membership.
     */
    @PostMapping(value = "/import-file-client", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    @RequiresPermission(resource = "POSITION_APPROVALS", operation = "APPROVE")
    public ResponseEntity<Imported> importFileForClient(@RequestParam Long projectId,
            @RequestParam("file") org.springframework.web.multipart.MultipartFile file,
            @RequestParam(required = false) String url) throws java.io.IOException {
        assertProjectAccess(projectId);
        return ResponseEntity.ok(service.importFile(projectId, file.getOriginalFilename(), file.getContentType(),
                file.getBytes(), url));
    }
    @PostMapping("/import-page-client")
    @RequiresPermission(resource = "POSITION_APPROVALS", operation = "APPROVE")
    public ResponseEntity<Imported> importPageForClient(@RequestBody PageRequest request) {
        assertProjectAccess(request.projectId());
        return ResponseEntity.ok(service.importPage(request.projectId(), request.url(), request.html()));
    }
    /** A material from typed fields, nothing is fetched (price by hand). */
    @PostMapping("/import-manual")
    @RequiresPermission(resource = "POSITION_APPROVALS", operation = "APPROVE")
    public ResponseEntity<Imported> importManual(@RequestBody ManualRequest request) {
        assertProjectAccess(request.projectId());
        return ResponseEntity.ok(service.importManual(request.projectId(), request.url(), request.model(),
                request.sellerName(), request.price()));
    }
    private void assertProjectAccess(Long projectId) {
        org.springframework.security.core.Authentication auth =
                org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || projectId == null) {
            throw new ForemenApiException(org.springframework.http.HttpStatus.NOT_FOUND, "error.entity.not.found",
                    projectId);
        }
        for (org.springframework.security.core.GrantedAuthority ga : auth.getAuthorities()) {
            if ("ROLE_ADMIN".equals(ga.getAuthority())) {
                return;
            }
        }
        if (!(auth.getPrincipal() instanceof Long userId)
                || !projectAccess.allowedProjectIds(userId).contains(projectId)) {
            throw new ForemenApiException(org.springframework.http.HttpStatus.NOT_FOUND, "error.entity.not.found",
                    projectId);
        }
    }
    public record ManualRequest(Long projectId, String url, String model, String sellerName,
                                java.math.BigDecimal price) {
    }
    public record PageRequest(Long projectId, String url, String html) {
    }

    public record SearchRequest(String query, Integer page, Long positionId) {
    }

    public record ImportRequest(Long projectId, String url) {
    }

    public record ImageRequest(String url, String imageUrl) {
    }
}
