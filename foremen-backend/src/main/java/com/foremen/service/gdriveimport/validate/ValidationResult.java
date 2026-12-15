package com.foremen.service.gdriveimport.validate;

import java.math.BigDecimal;
import java.util.List;

/**
 * FOR-05-04b (design B4) - result of one validator.
 *
 * @param code        validator code, also the report key
 * @param status      {@code PASS}, {@code WARN} or {@code FAIL}
 * @param messageCode machine-readable reason ({@code ok}, {@code mismatch}, {@code inputMissing:X})
 * @param mismatches  the compared figures that differ beyond the tolerance, with sheet rows
 */
public record ValidationResult(
        String code, ValidationStatus status, String messageCode, List<Mismatch> mismatches) {

    /** One compared pair. {@code subject} names what was compared (a category, a worker, a total). */
    public record Mismatch(String subject, BigDecimal expected, BigDecimal actual, Integer row) {
        public BigDecimal difference() {
            return actual.subtract(expected);
        }
    }

    public ValidationResult {
        mismatches = mismatches == null ? List.of() : List.copyOf(mismatches);
    }

    public static ValidationResult pass(String code) {
        return new ValidationResult(code, ValidationStatus.PASS, "ok", List.of());
    }

    public static ValidationResult inputMissing(String code, String what) {
        return new ValidationResult(code, ValidationStatus.WARN, "inputMissing:" + what, List.of());
    }

    /** {@code onMismatch} is FAIL or WARN; no mismatches means PASS. */
    public static ValidationResult of(String code, ValidationStatus onMismatch, List<Mismatch> mismatches) {
        if (mismatches.isEmpty()) {
            return pass(code);
        }
        return new ValidationResult(code, onMismatch, "mismatch", mismatches);
    }

    /** {@code messageCode} of a result whose every mismatch lies within the minor band (Requirement 23.2). */
    public static final String MINOR_DEVIATION = "minorDeviation";

    /**
     * FOR-05-04c (Requirement 23.2, 23.3): no mismatches is PASS; every mismatch within the minor band of the
     * unit is {@code WARN} with {@code minorDeviation}; any mismatch above the band is {@code FAIL}.
     */
    public static ValidationResult banded(String code, List<Mismatch> mismatches, Tolerances tolerances,
                                          Tolerances.Unit unit) {
        if (mismatches.isEmpty()) {
            return pass(code);
        }
        boolean major = mismatches.stream()
                .anyMatch(m -> tolerances.band(m.difference(), unit) == Tolerances.Band.MAJOR);
        return major
                ? new ValidationResult(code, ValidationStatus.FAIL, "mismatch", mismatches)
                : new ValidationResult(code, ValidationStatus.WARN, MINOR_DEVIATION, mismatches);
    }

    /** {@code messageCode} of a category-split FAIL accepted because the total ties out (Requirement 23.6). */
    public static final String CATEGORY_ONLY = "categoryOnly";

    /** The same mismatches as a {@code WARN} with {@code categoryOnly} (Requirement 23.6). */
    public ValidationResult asCategoryOnly() {
        return new ValidationResult(code, ValidationStatus.WARN, CATEGORY_ONLY, mismatches);
    }

    public boolean categoryOnly() {
        return status == ValidationStatus.WARN && CATEGORY_ONLY.equals(messageCode);
    }

    public boolean minorDeviation() {
        return status == ValidationStatus.WARN && (MINOR_DEVIATION.equals(messageCode) || CATEGORY_ONLY.equals(messageCode));
    }

    public boolean failed() {
        return status == ValidationStatus.FAIL;
    }
}
