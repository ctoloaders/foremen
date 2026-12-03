package com.foremen.controller.model;

import java.util.List;
import java.util.Map;

/**
 * Single-user detail DTO returned by {@code GET /api/users/{id}} (the user admin edit view).
 *
 * <p>FOR-05-10b (R1.5) — {@code workCategories} carries the user's ordered default
 * User_Work_Categories (id + localized name, ru → pl → code fallback). It is populated for WORKER
 * users only; a non-WORKER user carries an empty list (D-worker-only).
 */
public record UserDtoExtendedModel(
        Long id,
        String name,
        String email,
        String phone,
        Long roleId,
        String roleName,
        boolean active,
        String locale,
        Map<String, Object> displayPreferences,
        List<RefDto> workCategories,
        // FOR-02-07 — OPTIONAL worker-type (id + localized name) for a WORKER user; null otherwise.
        RefDto workerType,
        // FOR-07-06 (R3) — seniority supplement fraction; always 0 for a non-WORKER user.
        java.math.BigDecimal seniorityPct,
        // FOR-05-10c bugfix: worker output norm per day (sales price); null = global default.
        java.math.BigDecimal dailyOutputNorm
) {
    public UserDtoExtendedModel(Long id, String name, String email, String phone, Long roleId,
                                String roleName, boolean active, String locale,
                                Map<String, Object> displayPreferences, List<RefDto> workCategories,
                                RefDto workerType, java.math.BigDecimal seniorityPct) {
        this(id, name, email, phone, roleId, roleName, active, locale, displayPreferences,
                workCategories, workerType, seniorityPct, null);
    }
}
