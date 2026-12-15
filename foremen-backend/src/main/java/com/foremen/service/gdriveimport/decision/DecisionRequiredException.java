package com.foremen.service.gdriveimport.decision;

import com.foremen.service.gdriveimport.parse.DecisionRequest;

/**
 * FOR-05-04c (Requirements 24.2, 24.13; design G3, G4) - thrown by a writer's {@code precheck} or {@code parse}
 * when its group needs a user decision and the job has no resolved one. Carries everything
 * {@link GdriveImportDecisionService#raise} stores. Generic over the decision code and the unit. It is a
 * control-flow signal, so it keeps no stack trace.
 */
public class DecisionRequiredException extends RuntimeException {

    private final String section;
    private final DecisionRequest request;
    private final DecisionCandidates.Result candidates;
    private final String unit;

    /**
     * @param section    the section that pauses ({@code ESTIMATE} or {@code ROOMS})
     * @param request    the request of the parse outcome
     * @param candidates the candidates and the recommended one
     * @param unit       {@code MONEY} or {@code AREA}
     */
    public DecisionRequiredException(String section, DecisionRequest request,
                                     DecisionCandidates.Result candidates, String unit) {
        super("Decision required: " + request.code() + " for section " + section, null, false, false);
        this.section = section;
        this.request = request;
        this.candidates = candidates;
        this.unit = unit;
    }

    public String section() {
        return section;
    }

    public DecisionRequest request() {
        return request;
    }

    public DecisionCandidates.Result candidates() {
        return candidates;
    }

    public String unit() {
        return unit;
    }
}
