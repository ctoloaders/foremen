package com.foremen.service.model;

import java.util.List;

/**
 * FOR-05-14 (Requirement 7.2): the matching targets of one procurement line's project, for the
 * company procurement screen: the purchase-plan materials and the estimate's works with their
 * categories.
 */
public record MatchCandidatesModel(
        Long projectId,
        List<Material> materials,
        List<WorkTargetModel> workTargets) {

    /** A purchase-plan material the line can be matched to. */
    public record Material(Long materialId, String name, String manufacturer, String category) {
    }
}
