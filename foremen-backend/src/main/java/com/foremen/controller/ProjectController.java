package com.foremen.controller;

import com.foremen.config.security.PermissionResource;
import com.foremen.config.security.RequiresPermission;
import com.foremen.controller.model.ActivateProjectRequest;
import com.foremen.controller.model.CreateProjectRequest;
import com.foremen.controller.model.ProjectBankAccountRequest;
import com.foremen.controller.model.ProjectBankAccountResponse;
import com.foremen.controller.model.ProjectCreateResponse;
import com.foremen.controller.model.ProjectListDto;
import com.foremen.controller.model.ProjectReadDto;
import com.foremen.controller.model.ProjectUpdateRequest;
import com.foremen.controller.model.ProjectMemberSummaryDto;
import com.foremen.controller.model.ClientBlock;
import com.foremen.controller.model.ProjectUpdateResponse;
import com.foremen.controller.model.mapper.ProjectControllerMapper;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.mapper.ControllerToServiceMapper;
import com.foremen.service.AdminService;
import com.foremen.service.ProjectActivationService;
import com.foremen.service.ProjectBankAccountService;
import com.foremen.service.ProjectService;
import com.foremen.config.security.PermissionOperation;
import com.foremen.service.model.ProjectServiceExtendedModel;
import com.foremen.service.model.ProjectServiceModel;
import com.foremen.service.model.mapper.AuditServiceMapper;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller for {@code Project} (FOR-04-13), mapped at {@code /api/projects}.
 *
 * <p>It implements {@link AdminController}, inheriting the generic list/read/update/delete/count/
 * metadata/i18n endpoints (each keeping its {@code @PermissionOperation}), and combines them with
 * the class-level {@link PermissionResource}{@code ("PROJECTS")} so every inherited handler resolves
 * to a {@code PROJECTS}/{operation} pair (Requirements 6.1, 6.2).
 *
 * <p><b>Custom create.</b> Projects are created only through the custom transactional
 * {@link #create(CreateProjectRequest)} handler. It <strong>overrides</strong> the inherited generic
 * single-create, reusing (rather than duplicating) the interface's root {@code @PostMapping} so there
 * is exactly one root {@code POST /api/projects} handler, and declares its own
 * {@link RequiresPermission}{@code (resource="PROJECTS", operation="CREATE")} (Requirements 2.1,
 * 2.10). The generic (non-custom) create is additionally disabled at the service layer, which also
 * covers the still-mapped bulk-create path (Requirement 3.1). Generic list/read/update/delete remain
 * available and project-scoped (Requirement 3.2).
 */
@RestController
@RequestMapping("/api/projects")
@RequiredArgsConstructor
@PermissionResource("PROJECTS")
public class ProjectController implements AdminController<
        ProjectServiceModel,
        ProjectServiceExtendedModel,
        ProjectListDto,
        ProjectReadDto,
        ProjectEntity,
        Long,
        CreateProjectRequest,
        ProjectCreateResponse,
        ProjectUpdateRequest,
        ProjectUpdateResponse> {

    private final ProjectService service;
    private final ProjectActivationService projectActivationService;
    private final ProjectBankAccountService projectBankAccountService;
    private final com.foremen.service.ProjectWorkExecutorService projectWorkExecutorService;
    private final ProjectControllerMapper controllerMapper;
    private final AuditServiceMapper auditServiceMapper;
    private final com.foremen.service.document.ProjectTemplateViewService projectTemplateViewService;
    private final com.foremen.service.document.ProjectTemplateFieldsService projectTemplateFieldsService;

    @Override
    public ControllerToServiceMapper<ProjectServiceModel, ProjectServiceExtendedModel,
            ProjectListDto, ProjectReadDto,
            CreateProjectRequest, ProjectCreateResponse,
            ProjectUpdateRequest, ProjectUpdateResponse> getMapper() {
        return controllerMapper;
    }

    @Override
    public AdminService<ProjectServiceModel, ProjectServiceExtendedModel,
            ProjectEntity, Long> getService() {
        return service;
    }

    @Override
    public AuditServiceMapper getAuditServiceMapper() {
        return auditServiceMapper;
    }

    /**
     * Custom transactional project-creation endpoint (Requirements 2.1, 2.10). Overrides the
     * inherited generic single-create so it <strong>replaces</strong> the root {@code POST
     * /api/projects} mapping (the inherited {@code @PostMapping} is retained through the interface,
     * avoiding a duplicate handler) with the custom orchestrator delegating to
     * {@link ProjectService#createProject(CreateProjectRequest)} (task 3.5), and returns HTTP
     * {@code 201 Created} with the created project.
     *
     * <p>It declares its own {@link RequiresPermission}{@code (resource="PROJECTS",
     * operation="CREATE")}, which takes precedence over the class {@link PermissionResource} +
     * inherited {@code @PermissionOperation} combination, so the endpoint resolves to
     * {@code PROJECTS}/{@code CREATE}. The generic (non-custom) create is additionally disabled at
     * the service layer, covering the still-mapped bulk-create path too (Requirement 3.1).
     */
    @Override
    @PostMapping
    @RequiresPermission(resource = "PROJECTS", operation = "CREATE")
    public ResponseEntity<ProjectCreateResponse> create(
            @Valid @RequestBody CreateProjectRequest request) {
        ProjectCreateResponse response = service.createProject(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    /**
     * List projection (task 7.1). Overrides the inherited generic {@link AdminController#find} so
     * each returned {@link ProjectListDto} carries the {@code members} collection and the derived
     * {@code client} (design Change 2/3), which the base MapStruct mapping deliberately leaves
     * {@code ignore}d. Delegates to {@link ProjectService#findProjected(Pageable, String)}, which
     * reuses the inherited access-filtered/sorted/paged query and batch-hydrates the team in one
     * extra bounded query (no N+1). {@code addCustomQueryCondition} is applied for parity with the
     * generic flow, and the endpoint keeps resolving to {@code PROJECTS}/{@code READ}.
     */
    @Override
    @GetMapping
    @PermissionOperation("READ")
    public ResponseEntity<Page<ProjectListDto>> find(
            Pageable pageable,
            @RequestParam(name = "query", required = false) String query) {
        Page<ProjectListDto> page = service.findProjected(pageable, addCustomQueryCondition(query));
        return ResponseEntity.ok(page);
    }

    /**
     * Extended-list projection (task 7.1). Mirrors {@link #find(Pageable, String)} for the
     * {@code /extended} endpoint so extended list rows also carry the projected {@code members} +
     * derived {@code client}.
     */
    @Override
    @GetMapping("/extended")
    @PermissionOperation("READ")
    public ResponseEntity<Page<ProjectReadDto>> findExtended(
            Pageable pageable,
            @RequestParam(name = "query", required = false) String query) {
        Page<ProjectListDto> page = service.findProjected(pageable, addCustomQueryCondition(query));
        Page<ProjectReadDto> extended = page.map(ProjectController::toReadDto);
        return ResponseEntity.ok(extended);
    }

    /**
     * Single-record projection (task 7.1). Overrides the inherited generic {@link
     * AdminController#findById} so the returned {@link ProjectReadDto} carries the {@code members}
     * collection and the derived {@code client}. Delegates to
     * {@link ProjectService#findByIdProjected(Long)}, which reuses the by-id membership assertion
     * (non-member reads are denied) before projecting the team.
     */
    @Override
    @GetMapping("/{id}")
    @PermissionOperation("READ")
    public ResponseEntity<ProjectReadDto> findById(@PathVariable Long id) {
        return ResponseEntity.ok(service.findByIdProjected(id));
    }

    /**
     * FOR-05-12 (Requirements 1.5, 3; design §Backend design → Changed components → ProjectController)
     * — the explicit, readiness-gated project-activation endpoint ({@code pre-activation → ACTIVE}).
     * Delegates to the single server-side gate {@link ProjectActivationService#activate(Long,
     * boolean)} (task 2.1), then returns the rich read projection via
     * {@link ProjectService#findByIdProjected(Long)} — the same shape {@link #findById(Long)} returns
     * and the frontend already consumes (the projection re-reads + projects after the committed
     * activation).
     *
     * <p>The optional {@link ActivateProjectRequest} body carries {@code force}; when the body is
     * omitted it is treated as {@code force = false} (a normal gated activation). Force is honored
     * only for an ADMIN/MANAGER caller and bypasses only the readiness gate (the service enforces the
     * access/permission gates regardless).
     *
     * <p>Guarded with a method-level {@link RequiresPermission}{@code (PROJECTS, UPDATE)}; combined
     * with the controller's class-level {@link PermissionResource}{@code ("PROJECTS")} this makes the
     * endpoint fully annotated so {@code PermissionAnnotationValidator} passes at startup.
     *
     * @param id      the project to activate
     * @param request the optional activation body ({@code force}); may be {@code null} when omitted
     * @return HTTP 200 with the updated project read DTO
     */
    @PostMapping("/{id}/activate")
    @RequiresPermission(resource = "PROJECTS", operation = "UPDATE")
    public ResponseEntity<ProjectReadDto> activate(
            @PathVariable Long id,
            @RequestBody(required = false) ActivateProjectRequest request) {
        boolean force = request != null && request.forceOrFalse();
        projectActivationService.activate(id, force);
        return ResponseEntity.ok(service.findByIdProjected(id));
    }

    /**
     * Adds a client (existing CLIENT user or a new invited one) to an existing project, for the
     * project edit form. Same semantics as the {@code client} block of {@code POST /api/projects}.
     */
    @PostMapping("/{id}/client")
    @RequiresPermission(resource = "PROJECTS", operation = "UPDATE")
    public ResponseEntity<ProjectMemberSummaryDto> addClient(
            @PathVariable Long id,
            @Valid @RequestBody ClientBlock request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.addClient(id, request));
    }

    /**
     * FOR-11-06b: chooses (or clears) the project's payee account among the accounts of its work executor.
     * The generic update ignores the field, so this is its only write path. {@code PROJECTS} UPDATE plus
     * the service check (ADMIN only, else 403 {@code error.project.bankAccount.forbidden}).
     */
    @PutMapping("/{id}/bank-account")
    @RequiresPermission(resource = "PROJECTS", operation = "UPDATE")
    public ResponseEntity<ProjectBankAccountResponse> setBankAccount(
            @PathVariable Long id,
            @RequestBody ProjectBankAccountRequest request) {
        Long accountId = request == null ? null : request.workExecutorBankAccountId();
        String stored = projectBankAccountService.set(id, accountId);
        return ResponseEntity.ok(new ProjectBankAccountResponse(id, stored, stored == null ? null : accountId));
    }

    /**
     * FOR-05-14 (R1.4): links the project to a work executor (or clears the link). The generic update
     * ignores the field, so this is its only write path. {@code PROJECTS} UPDATE plus the service
     * check (ADMIN or ACTIVE MANAGER member, else 403 {@code error.project.workExecutor.forbidden}).
     */
    @PutMapping("/{id}/work-executor")
    @RequiresPermission(resource = "PROJECTS", operation = "UPDATE")
    public ResponseEntity<com.foremen.controller.model.ProjectWorkExecutorResponse> setWorkExecutor(
            @PathVariable Long id,
            @RequestBody com.foremen.controller.model.ProjectWorkExecutorRequest request) {
        Long stored = projectWorkExecutorService.set(id, request == null ? null : request.workExecutorId());
        return ResponseEntity.ok(new com.foremen.controller.model.ProjectWorkExecutorResponse(id, stored));
    }

    /**
     * FOR-05-08 (template placeholder values): the per-project snapshot of every value a document
     * template's {@code {Token}} placeholders can be filled from — the nested value groups plus a
     * flat {@code tokenName → value} map. Reuses the same merge resolver engine that fills a real
     * generated document, so the preview matches generation. {@code PROJECTS} READ (same gate as the
     * project by-id read; the service applies project-scope on load).
     *
     * @param projectId the project to resolve template values for
     * @return the resolved template-value view
     */
    @GetMapping("/{projectId}/template-view")
    @PermissionOperation("READ")
    public ResponseEntity<com.foremen.service.document.ProjectTemplateViewDTO> templateView(
            @PathVariable Long projectId) {
        return ResponseEntity.ok(projectTemplateViewService.getView(projectId));
    }

    /**
     * Fills project-owned template values that a merge left unresolved. One audit row is written
     * for {@code ProjectEntity} with operation {@code UPDATE_PROJECT_FIELDS}. {@code PROJECTS} UPDATE.
     */
    @PutMapping("/{projectId}/template-fields")
    @RequiresPermission(resource = "PROJECTS", operation = "UPDATE")
    public ResponseEntity<com.foremen.service.document.ProjectTemplateViewDTO> updateTemplateFields(
            @PathVariable Long projectId,
            @RequestBody com.foremen.service.document.UpdateProjectTemplateFieldsRequest request) {
        java.util.Map<String, Object> fields = request == null ? null : request.fields();
        return ResponseEntity.ok(projectTemplateFieldsService.update(projectId, fields));
    }

    /** Adapts a projected list DTO into the identically-shaped read DTO for the extended endpoint. */
    private static ProjectReadDto toReadDto(ProjectListDto dto) {
        return new ProjectReadDto(
                dto.id(),
                dto.name(),
                dto.address(),
                dto.googlePlaceId(),
                dto.formattedAddress(),
                dto.latitude(),
                dto.longitude(),
                dto.area(),
                dto.startDate(),
                dto.endDate(),
                dto.status(),
                dto.members(),
                dto.clients(),
                dto.client(),
                null,
                dto.vatRateId(),
                dto.packageApplied(),
                dto.offerPackageId(),
                dto.workExecutorId());
    }
}
