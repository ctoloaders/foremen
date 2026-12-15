package com.foremen.controller;

import java.util.List;
import java.util.Set;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.foremen.config.security.CallerContext;
import com.foremen.config.security.RequiresPermission;
import com.foremen.dao.model.GdriveImportMode;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.ProjectAccessCache;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.action.GdriveImportActionPreviewService;
import com.foremen.service.gdriveimport.action.GdriveImportActionPreviewService.Preview;
import com.foremen.service.gdriveimport.action.GdriveImportActionService;

import lombok.RequiredArgsConstructor;

/**
 * FOR-05-04c (design C7; Requirements 10.2, 18.2, 18.3) - per-section import actions of an existing project.
 * Guarded like the FOR-05-04b import endpoints: resource {@code PROJECTS} (no new resource), the project must
 * be accessible to the caller (ADMIN bypasses) or the answer is {@code 404 error.entity.not.found}. Starting
 * an action changes the project ({@code UPDATE}); the preview only reads ({@code READ}).
 */
@RestController
@RequestMapping("/api/projects")
@RequiredArgsConstructor
public class GdriveImportActionController {

    private static final String NOT_FOUND = "error.entity.not.found";

    private final GdriveImportActionService service;
    private final GdriveImportActionPreviewService previewService;
    private final ProjectAccessCache projectAccessCache;

    /** Body of {@code POST /api/projects/{id}/import/gdrive/sections}. */
    public record StartSectionActionRequest(GdriveImportMode action, List<GdriveImportSectionCode> sections,
                                            String fileId) {
    }

    /** Answer of the start endpoint. */
    public record StartSectionActionResult(Long jobId) {
    }

    @PostMapping("/{projectId}/import/gdrive/sections")
    @RequiresPermission(resource = "PROJECTS", operation = "UPDATE")
    public StartSectionActionResult start(@PathVariable Long projectId,
                                          @RequestBody StartSectionActionRequest request) {
        assertAccessible(projectId);
        Long jobId = service.start(CallerContext.currentUserId(), projectId, request.action(), request.sections(),
                request.fileId());
        return new StartSectionActionResult(jobId);
    }

    @GetMapping("/{projectId}/import/gdrive/sections/preview")
    @RequiresPermission(resource = "PROJECTS", operation = "READ")
    public Preview preview(@PathVariable Long projectId, @RequestParam("action") GdriveImportMode action,
                           @RequestParam("sections") List<GdriveImportSectionCode> sections) {
        assertAccessible(projectId);
        return previewService.preview(CallerContext.currentUserId(), projectId, action, sections);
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
