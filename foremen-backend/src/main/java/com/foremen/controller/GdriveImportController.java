package com.foremen.controller;

import java.util.Set;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.foremen.config.security.CallerContext;
import com.foremen.config.security.RequiresPermission;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.ProjectAccessCache;
import com.foremen.service.gdriveimport.GdriveImportDtoMapper;
import com.foremen.service.gdriveimport.GdriveImportDtoMapper.JobDto;
import com.foremen.service.gdriveimport.GdriveImportDtoMapper.ReportDto;
import com.foremen.service.gdriveimport.GdriveImportErrors;
import com.foremen.service.gdriveimport.GdriveImportService;
import com.foremen.service.gdriveimport.GdriveImportService.JobSnapshot;
import com.foremen.service.gdriveimport.GdriveImportService.StartResult;

import lombok.RequiredArgsConstructor;

/**
 * FOR-05-04b (Requirements 3.1, 3.4, 3.5, 14.2, 18.1, 21.4, 22.8; design B6) - start, progress, report and
 * cancel of a Google Drive project import.
 *
 * <p>Start is guarded like project creation ({@code PROJECTS}/{@code CREATE}) and runs in the caller's
 * security context, so the creator becomes a member of the new project. The reads use
 * {@code PROJECTS}/{@code READ}, cancel {@code PROJECTS}/{@code UPDATE}; all three additionally require
 * the project to be accessible to the caller (ADMIN bypasses) and answer {@code 404 error.entity.not.found}
 * otherwise. No new ABAC resource (design D9). The endpoints stay open while the project is locked
 * ({@code GdriveImportLockInterceptor}).
 */
@RestController
@RequestMapping("/api/projects")
@RequiredArgsConstructor
public class GdriveImportController {

    private static final String NOT_FOUND = "error.entity.not.found";

    private final GdriveImportService service;
    private final ProjectAccessCache projectAccessCache;

    /** Body of {@code POST /api/projects/import/gdrive}. */
    public record StartRequest(String fileId, String projectName, String address, String projectStatus) {

        public StartRequest(String fileId, String projectName, String address) {
            this(fileId, projectName, address, null);
        }
    }

    @PostMapping("/import/gdrive")
    @RequiresPermission(resource = "PROJECTS", operation = "CREATE")
    public StartResult start(@RequestBody StartRequest request) {
        return service.start(CallerContext.currentUserId(), request.fileId(), request.projectName(),
                request.address(), request.projectStatus());
    }

    /** The project's latest job; 404 {@code error.gdriveImport.notFound} when it has none. */
    @GetMapping("/{projectId}/import/gdrive/current")
    @RequiresPermission(resource = "PROJECTS", operation = "READ")
    public JobDto current(@PathVariable Long projectId) {
        assertAccessible(projectId);
        return GdriveImportDtoMapper.toJob(snapshot(projectId));
    }

    /** Sections, checkpoints and the review (absent while the job runs). */
    @GetMapping("/{projectId}/import/gdrive/report")
    @RequiresPermission(resource = "PROJECTS", operation = "READ")
    public ReportDto report(@PathVariable Long projectId) {
        assertAccessible(projectId);
        return GdriveImportDtoMapper.toReport(snapshot(projectId));
    }

    /** 204; 404 {@code error.gdriveImport.notFound} without a job, 409 {@code error.gdriveImport.notActive}. */
    @PostMapping("/{projectId}/import/gdrive/cancel")
    @RequiresPermission(resource = "PROJECTS", operation = "UPDATE")
    public ResponseEntity<Void> cancel(@PathVariable Long projectId) {
        assertAccessible(projectId);
        service.cancel(projectId);
        return ResponseEntity.noContent().build();
    }

    private JobSnapshot snapshot(Long projectId) {
        return service.current(projectId)
                .orElseThrow(() -> new ForemenApiException(HttpStatus.NOT_FOUND, GdriveImportErrors.NOT_FOUND));
    }

    private void assertAccessible(Long projectId) {
        if (isAdmin()) {
            return;
        }
        Long userId = CallerContext.currentUserId();
        Set<Long> allowed = userId == null ? null : projectAccessCache.get(userId);
        if (projectId == null || allowed == null || !allowed.contains(projectId)) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, NOT_FOUND, projectId);
        }
    }

    private static boolean isAdmin() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            return false;
        }
        for (GrantedAuthority ga : auth.getAuthorities()) {
            String a = ga.getAuthority();
            if ("ROLE_ADMIN".equals(a) || "ADMIN".equals(a)) {
                return true;
            }
        }
        return false;
    }
}
