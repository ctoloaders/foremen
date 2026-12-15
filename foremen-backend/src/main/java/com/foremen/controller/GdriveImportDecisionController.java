package com.foremen.controller;

import java.util.Set;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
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
import com.foremen.service.gdriveimport.GdriveImportDtoMapper.DecisionDto;
import com.foremen.service.gdriveimport.decision.GdriveImportDecisionService;

import lombok.RequiredArgsConstructor;

/**
 * FOR-05-04c (Requirements 25.1, 25.2, 31.3) - answers a decision that paused a Google Drive import. Guarded
 * like the other import endpoints: resource {@code PROJECTS} with {@code UPDATE} (no new resource), and the
 * project must be accessible to the caller (ADMIN bypasses) or the answer is
 * {@code 404 error.entity.not.found}. The service refuses a choice that is not a candidate (400
 * {@code decisionChoiceInvalid}), a decision that is not pending or not of the active job (409
 * {@code decisionNotPending}) and an unknown id (404 {@code decisionNotFound}).
 */
@RestController
@RequestMapping("/api/projects")
@RequiredArgsConstructor
public class GdriveImportDecisionController {

    private static final String NOT_FOUND = "error.entity.not.found";

    private final GdriveImportDecisionService service;
    private final ProjectAccessCache projectAccessCache;

    /** Body of {@code POST /api/projects/{id}/import/gdrive/decisions/{decisionId}}. */
    public record ResolveDecisionRequest(String choice) {
    }

    @PostMapping("/{projectId}/import/gdrive/decisions/{decisionId}")
    @RequiresPermission(resource = "PROJECTS", operation = "UPDATE")
    public DecisionDto resolve(@PathVariable Long projectId, @PathVariable Long decisionId,
                               @RequestBody ResolveDecisionRequest request) {
        assertAccessible(projectId);
        return GdriveImportDtoMapper.toDecision(
                service.resolve(projectId, decisionId, request == null ? null : request.choice(),
                        CallerContext.currentUserId()));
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
