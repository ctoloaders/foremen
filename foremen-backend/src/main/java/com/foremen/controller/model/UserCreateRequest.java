package com.foremen.controller.model;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.List;
import java.util.Map;

/**
 * Create payload for the generic user admin editor ({@code POST /api/users}).
 *
 * <p>FOR-05-10b (R1.1) — {@code workCategoryIds} carries the ordered, distinct default list of
 * Work_Categories a WORKER user can perform (User_Work_Categories). The list is applied only when
 * the resolved role is WORKER (D-worker-only); for a non-WORKER user it is ignored and the user's
 * list stays empty (R1.4). A null/omitted list means "no categories". Order is preserved; validation
 * (duplicate -> {@code error.user.workCategories.duplicate}, unknown/inactive ->
 * {@code error.user.workCategories.invalid}) lives in {@code UserService}.
 */
public record UserCreateRequest(
        @NotBlank String name,
        // FOR-02-07 bug #26: optional for a WORKER, required for other roles (checked in UserService).
        @Email String email,
        String phone,
        @NotNull Long roleId,
        String locale,
        Map<String, Object> displayPreferences,
        List<Long> workCategoryIds,
        // FOR-02-07 — OPTIONAL worker-type id, applied only when the resolved role is WORKER
        // (D-worker-only); null/omitted means "no worker type". Validation lives in UserService.
        Long workerTypeId,
        // FOR-07-06 (R3.1–R3.3) — OPTIONAL seniority supplement as a fraction (0.02 = 2%), applied
        // only for a WORKER user; null/omitted = 0, outside [0, 1] -> 400. Validation in UserService.
        java.math.BigDecimal seniorityPct,
        // FOR-05-10c bugfix: OPTIONAL worker output norm per day (sales price), WORKER only, > 0.
        java.math.BigDecimal dailyOutputNorm
) {
    public UserCreateRequest(String name, String email, String phone, Long roleId, String locale,
                             Map<String, Object> displayPreferences, List<Long> workCategoryIds,
                             Long workerTypeId, java.math.BigDecimal seniorityPct) {
        this(name, email, phone, roleId, locale, displayPreferences, workCategoryIds,
                workerTypeId, seniorityPct, null);
    }
}
