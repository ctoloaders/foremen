package com.foremen.service.gdriveimport.parse;

import com.foremen.service.gdriveimport.section.SectionFailedException;
import com.foremen.service.gdriveimport.validate.ValidationResult;

import java.util.List;

/**
 * FOR-05-04b (Requirement 4.5) - a sheet group that is not accepted: the script result and the AI
 * re-parse (or its absence) both failed, or the group is essential and still fails a validator. The
 * section that needs the group ends {@code FAILED}; its dependents are skipped.
 */
public class GroupParseFailedException extends SectionFailedException {

    public static final String FAILURE_CODE = "error.gdriveImport.parseFailed";

    private final ParseGroup group;
    private final String parseMethod;
    private final List<ValidationResult> validators;
    private final List<String> fallbackMessages;
    private final String aiFailureCode;

    public GroupParseFailedException(ParseGroup group, String parseMethod, List<ValidationResult> validators,
                                     List<String> fallbackMessages, String aiFailureCode) {
        super(FAILURE_CODE);
        this.group = group;
        this.parseMethod = parseMethod;
        this.validators = List.copyOf(validators);
        this.fallbackMessages = List.copyOf(fallbackMessages);
        this.aiFailureCode = aiFailureCode;
    }

    public ParseGroup group() {
        return group;
    }

    /** {@code SCRIPT} when no AI result was produced, {@code AI} when the AI answer was the last one checked. */
    public String parseMethod() {
        return parseMethod;
    }

    public List<ValidationResult> validators() {
        return validators;
    }

    public List<String> fallbackMessages() {
        return fallbackMessages;
    }

    public String aiFailureCode() {
        return aiFailureCode;
    }

    @Override
    public String getMessage() {
        return FAILURE_CODE + " group=" + group + " messages=" + fallbackMessages + " ai=" + aiFailureCode;
    }
}
