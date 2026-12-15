package com.foremen.service.gdriveimport.parse;

import java.util.Map;

/**
 * FOR-05-04c (Requirements 24.1, 24.12; design F4) - what a group's parse hands to the writer instead of
 * failing: a question only the user can answer.
 *
 * @param code    decision code ({@code ESTIMATE_TOTAL} or {@code FLOOR_AREA})
 * @param group   the parse group that raised it ({@code OFERTA} or {@code WYMIARY})
 * @param details figures shown with the decision (category differences, declared total, rooms sum, ...)
 */
public record DecisionRequest(String code, String group, Map<String, Object> details) {

    public DecisionRequest {
        details = details == null ? Map.of() : Map.copyOf(details);
    }
}
