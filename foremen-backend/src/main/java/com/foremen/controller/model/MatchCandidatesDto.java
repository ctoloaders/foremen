package com.foremen.controller.model;

import java.util.List;

/** Matching targets of a procurement line's project (FOR-05-14, Requirement 7.2). */
public record MatchCandidatesDto(
        Long projectId,
        List<Material> materials,
        List<WorkTargetDto> workTargets) {

    /** A purchase-plan material the line can be matched to. */
    public record Material(Long materialId, String name, String manufacturer, String category) {
    }
}
