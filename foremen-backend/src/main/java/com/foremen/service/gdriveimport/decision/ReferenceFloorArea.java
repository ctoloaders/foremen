package com.foremen.service.gdriveimport.decision;

import com.foremen.dao.model.DecisionEntity;

import java.math.BigDecimal;

/**
 * FOR-05-04c (Requirement 25.10; design G3) - the Reference_Floor_Area of a job in m²: the chosen value of its
 * resolved {@code FLOOR_AREA} decision, or {@code null} when the job has none. Pure; it changes no room.
 */
public final class ReferenceFloorArea {

    private ReferenceFloorArea() {
    }

    /** The chosen area of {@code decision}, or null when it is absent, not resolved or of another code. */
    public static BigDecimal of(DecisionEntity decision) {
        return ReferenceTotal.chosen(decision, DecisionCandidates.FLOOR_AREA);
    }
}
