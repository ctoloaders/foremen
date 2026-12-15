package com.foremen.service.gdriveimport.parse;

import com.foremen.service.gdriveimport.validate.ValidationResult;

import java.util.List;
import java.util.Optional;

/**
 * FOR-05-04b (Requirements 4.3, 4.4) - an accepted parse of one group.
 *
 * @param result           the accepted parser envelope ({@code ok=true})
 * @param parseMethod      {@link #SCRIPT} or {@link #AI}
 * @param validators       the validator results of the accepted result (a FAIL stays in the list when the
 *                         group was accepted with a warning)
 * @param fallbackMessages the structural and validator messages that triggered the AI re-parse; empty when
 *                         the script result was accepted at once
 * @param acceptedWithWarning true when a non-essential group was accepted although a validator still FAILs
 * @param aiFailureCode    why the AI re-parse did not deliver an accepted result, or {@code null}
 * @param decision         FOR-05-04c: a question for the user (money-total or floor-area conflict) instead of
 *                         a failure; empty otherwise
 */
public record ParseOutcome(
        ParseResult result,
        String parseMethod,
        List<ValidationResult> validators,
        List<String> fallbackMessages,
        boolean acceptedWithWarning,
        String aiFailureCode,
        Optional<DecisionRequest> decision) {

    public static final String SCRIPT = "SCRIPT";
    public static final String AI = "AI";

    /** An outcome without a decision request (every construction before FOR-05-04c). */
    public ParseOutcome(ParseResult result, String parseMethod, List<ValidationResult> validators,
                        List<String> fallbackMessages, boolean acceptedWithWarning, String aiFailureCode) {
        this(result, parseMethod, validators, fallbackMessages, acceptedWithWarning, aiFailureCode, Optional.empty());
    }

    public ParseOutcome {
        decision = decision == null ? Optional.empty() : decision;
        validators = validators == null ? List.of() : List.copyOf(validators);
        fallbackMessages = fallbackMessages == null ? List.of() : List.copyOf(fallbackMessages);
    }

    /** A result that was not checked by the orchestrator (tests, plain loaders). */
    public static ParseOutcome unchecked(ParseResult result) {
        return new ParseOutcome(result, SCRIPT, List.of(), List.of(), false, null);
    }
}
