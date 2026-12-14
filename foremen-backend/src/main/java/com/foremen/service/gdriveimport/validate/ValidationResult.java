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

    public boolean failed() {
        return status == ValidationStatus.FAIL;
    }
}
