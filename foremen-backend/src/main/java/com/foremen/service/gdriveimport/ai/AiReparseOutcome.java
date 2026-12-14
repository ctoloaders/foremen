package com.foremen.service.gdriveimport.ai;

import com.foremen.service.gdriveimport.parse.ParseResult;

/**
 * FOR-05-04b - answer of one AI re-parse. Either a schema-checked {@link ParseResult}, or a failure
 * with a stable {@code failureCode}; a failed outcome means the group stays failed (Requirement 4.5).
 */
public record AiReparseOutcome(ParseResult result, String failureCode) {

    public static final String DISABLED = "aiDisabled";
    public static final String CALL_FAILED = "aiCallFailed";
    public static final String EMPTY_ANSWER = "aiEmptyAnswer";
    public static final String INVALID_JSON = "aiInvalidJson";
    public static final String SCHEMA_VIOLATION = "aiSchemaViolation";
    public static final String NOT_OK = "aiNotOk";

    public static AiReparseOutcome success(ParseResult result) {
        return new AiReparseOutcome(result, null);
    }

    public static AiReparseOutcome failed(String failureCode) {
        return new AiReparseOutcome(null, failureCode);
    }

    public boolean ok() {
        return result != null;
    }
}
