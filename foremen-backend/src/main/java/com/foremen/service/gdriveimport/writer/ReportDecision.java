package com.foremen.service.gdriveimport.writer;

import java.time.LocalDate;

import com.foremen.service.gdriveimport.status.ImportProjectStatus;

/**
 * FOR-05-04c (design I3, Requirement 30) - whether a placed worker line gets a work report. Pure.
 *
 * <p>{@code DRAFT} gives no report; {@code ACTIVE} gives one only for a past stage, that is a stage whose end is
 * strictly before the reference date; the period is then exactly the stage start and end.
 *
 * @param kind the outcome
 * @param from the stage start, set for {@link Kind#CREATE} only
 * @param to the stage end, set for {@link Kind#CREATE} only
 */
public record ReportDecision(Kind kind, LocalDate from, LocalDate to) {

    /** The outcome of the rule. */
    public enum Kind {
        CREATE, DEFER_NOT_PAST, NO_STAGE_DATES, DRAFT_SKIP
    }

    public static ReportDecision of(ImportProjectStatus status, LocalDate stageStart, LocalDate stageEnd,
                                    LocalDate referenceDate) {
        if (status == ImportProjectStatus.DRAFT) {
            return new ReportDecision(Kind.DRAFT_SKIP, null, null);
        }
        if (stageStart == null || stageEnd == null) {
            return new ReportDecision(Kind.NO_STAGE_DATES, null, null);
        }
        if (referenceDate != null && stageEnd.isBefore(referenceDate)) {
            return new ReportDecision(Kind.CREATE, stageStart, stageEnd);
        }
        return new ReportDecision(Kind.DEFER_NOT_PAST, null, null);
    }
}
