package com.foremen.service.gdriveimport.decision;

import com.foremen.dao.model.DecisionEntity;
import com.foremen.dao.model.DecisionStatus;

import java.math.BigDecimal;

/**
 * FOR-05-04c (Requirement 25.5; design G3) - the Reference_Total of a job: the chosen amount of its resolved
 * {@code ESTIMATE_TOTAL} decision, or {@code null} when the job has none. Pure; it changes no figure.
 */
public final class ReferenceTotal {

    private ReferenceTotal() {
    }

    /** The chosen amount of {@code decision}, or null when it is absent, not resolved or of another code. */
    public static BigDecimal of(DecisionEntity decision) {
        return chosen(decision, DecisionCandidates.ESTIMATE_TOTAL);
    }

    static BigDecimal chosen(DecisionEntity decision, String code) {
        if (decision == null || decision.getStatus() != DecisionStatus.RESOLVED
                || !code.equals(decision.getDecisionCode())) {
            return null;
        }
        return decision.getChosenValue();
    }
}
