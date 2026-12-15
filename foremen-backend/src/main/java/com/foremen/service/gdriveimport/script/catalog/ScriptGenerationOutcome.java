package com.foremen.service.gdriveimport.script.catalog;

/**
 * FOR-05-04c (design B1/B3, Requirement 3.1, 3.5) - answer of one script generation: the Python source
 * of the new version, or a failure with a stable {@code failureCode}.
 */
public record ScriptGenerationOutcome(String source, String failureCode) {

    public static final String DISABLED = "generatorDisabled";
    public static final String CALL_FAILED = "generatorCallFailed";
    public static final String EMPTY_ANSWER = "generatorEmptyAnswer";
    public static final String NO_SOURCE = "generatorNoSource";

    public static ScriptGenerationOutcome success(String source) {
        return new ScriptGenerationOutcome(source, null);
    }

    public static ScriptGenerationOutcome failed(String failureCode) {
        return new ScriptGenerationOutcome(null, failureCode);
    }

    public boolean ok() {
        return source != null && !source.isBlank();
    }
}
