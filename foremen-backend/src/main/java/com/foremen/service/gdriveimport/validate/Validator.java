package com.foremen.service.gdriveimport.validate;

import com.foremen.service.gdriveimport.parse.ParseGroup;

/**
 * FOR-05-04b (design B4) - one cross-check of parsed data. A validator is stateless; tolerances come
 * with the context.
 */
public interface Validator {

    /** Stable code of the check (report key, i18n key {@code gdriveImport.validator.<code>}). */
    String code();

    /** The group whose section task runs the check (it owns the figure). */
    ParseGroup ownerGroup();

    /**
     * The group the AI re-parses when this validator FAILs, or {@code null} when the validator never
     * triggers a re-parse (WARN-only checks).
     */
    ParseGroup reparseGroup();

    ValidationResult validate(ValidationContext context);
}
