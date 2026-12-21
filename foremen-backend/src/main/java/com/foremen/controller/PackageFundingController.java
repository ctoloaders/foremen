package com.foremen.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.foremen.config.security.RequiresPermission;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.ProjectScheduleService;
import com.foremen.service.procurement.packagefunding.PackageFundingBudget;
import com.foremen.service.procurement.packagefunding.PackageFundingBudgetService;
import com.foremen.service.procurement.packagefunding.PackageFundingResult;
import com.foremen.service.procurement.packagefunding.PackageFundingService;

import lombok.RequiredArgsConstructor;

/**
 * FOR-11-08 (R3): funding of package positions from paid works money. Both endpoints need the
 * {@code PURCHASE_POSITIONS} UPDATE grant and the MANAGER or ADMIN role.
 */
@RestController
@RequiredArgsConstructor
public class PackageFundingController {

    private final PackageFundingService fundingService;
    private final PackageFundingBudgetService budgetService;
    private final ProjectScheduleService projectScheduleService;

    /** The funding budget figures of a project; with {@code positionId} also the gross amount of that position (R3.5). */
    @GetMapping("/api/projects/{projectId}/package-funding/budget")
    @RequiresPermission(resource = "PURCHASE_POSITIONS", operation = "UPDATE")
    public ResponseEntity<PackageFundingBudget> budget(@PathVariable Long projectId,
                                                       @RequestParam(required = false) Long positionId) {
        requireManager();
        projectScheduleService.loadAccessibleProject(projectId);
        return ResponseEntity.ok(budgetService.budget(projectId, positionId));
    }

    /** Funds a client-approved package position from paid works money (R3.1-R3.4). */
    @PostMapping("/api/purchase-positions/{id}/fund-from-works")
    @RequiresPermission(resource = "PURCHASE_POSITIONS", operation = "UPDATE")
    public ResponseEntity<PackageFundingResult> fund(@PathVariable Long id) {
        requireManager();
        return ResponseEntity.ok(fundingService.fund(id));
    }

    private static void requireManager() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null) {
            for (GrantedAuthority ga : auth.getAuthorities()) {
                String a = ga.getAuthority();
                if ("ADMIN".equals(a) || "MANAGER".equals(a) || "ROLE_ADMIN".equals(a) || "ROLE_MANAGER".equals(a)) {
                    return;
                }
            }
        }
        throw new ForemenApiException(HttpStatus.FORBIDDEN, "error.access.denied");
    }
}
