package com.foremen.service.payroll;

/**
 * Which workers the company payroll table keeps for the selected period.
 */
public enum PayrollListView {
    /** Every worker, including those with no work in the period. */
    ALL,
    /** A room assignment (or a category bar, before adoption) overlaps the period. */
    ACTIVE,
    /** Active, and the period is not settled. */
    UNPAID,
    /** The period balance is settled. */
    PAID;

    public static PayrollListView parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return ALL;
        }
        try {
            return valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            return ALL;
        }
    }
}
