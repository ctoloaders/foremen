package com.foremen.service.gdriveimport.writer;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.foremen.service.gdriveimport.status.ImportProjectStatus;
import com.foremen.service.gdriveimport.writer.ReportDecision.Kind;

/**
 * FOR-05-04c task 24.3 - the {@link ReportDecision} rule on its own: draft, past, running, future and undated
 * stages, and the period of a created report.
 *
 * <p>Validates: Requirements 30.1, 30.2, 30.4, 30.5, 30.7, 30.8
 */
class ReportDecisionTest {

    private static final LocalDate REF = LocalDate.of(2026, 3, 10);

    @Test
    @DisplayName("DRAFT gives no report even for a past stage")
    void draftSkipsEvenAPastStage() {
        ReportDecision d = ReportDecision.of(ImportProjectStatus.DRAFT, REF.minusDays(10), REF.minusDays(5), REF);
        assertThat(d.kind()).isEqualTo(Kind.DRAFT_SKIP);
        assertThat(d.from()).isNull();
        assertThat(d.to()).isNull();
    }

    @Test
    @DisplayName("ACTIVE with a past stage creates a report with exactly the stage dates")
    void activePastStageCreates() {
        ReportDecision d = ReportDecision.of(ImportProjectStatus.ACTIVE, REF.minusDays(10), REF.minusDays(1), REF);
        assertThat(d.kind()).isEqualTo(Kind.CREATE);
        assertThat(d.from()).isEqualTo(REF.minusDays(10));
        assertThat(d.to()).isEqualTo(REF.minusDays(1));
    }

    @Test
    @DisplayName("ACTIVE with a running stage (ends on or after the reference date) is deferred")
    void activeRunningStageIsDeferred() {
        assertThat(ReportDecision.of(ImportProjectStatus.ACTIVE, REF.minusDays(3), REF, REF).kind())
                .isEqualTo(Kind.DEFER_NOT_PAST);
        assertThat(ReportDecision.of(ImportProjectStatus.ACTIVE, REF.minusDays(3), REF.plusDays(2), REF).kind())
                .isEqualTo(Kind.DEFER_NOT_PAST);
    }

    @Test
    @DisplayName("ACTIVE with a future stage is deferred")
    void activeFutureStageIsDeferred() {
        ReportDecision d = ReportDecision.of(ImportProjectStatus.ACTIVE, REF.plusDays(1), REF.plusDays(9), REF);
        assertThat(d.kind()).isEqualTo(Kind.DEFER_NOT_PAST);
        assertThat(d.from()).isNull();
        assertThat(d.to()).isNull();
    }

    @Test
    @DisplayName("ACTIVE with a stage without dates gives NO_STAGE_DATES")
    void activeUndatedStage() {
        assertThat(ReportDecision.of(ImportProjectStatus.ACTIVE, null, null, REF).kind())
                .isEqualTo(Kind.NO_STAGE_DATES);
        assertThat(ReportDecision.of(ImportProjectStatus.ACTIVE, REF.minusDays(2), null, REF).kind())
                .isEqualTo(Kind.NO_STAGE_DATES);
    }

    @Test
    @DisplayName("a later reference date turns a deferred stage into a created one (catch-up)")
    void catchUpAfterTimePassed() {
        LocalDate start = REF.plusDays(1);
        LocalDate end = REF.plusDays(5);
        assertThat(ReportDecision.of(ImportProjectStatus.ACTIVE, start, end, REF).kind())
                .isEqualTo(Kind.DEFER_NOT_PAST);
        assertThat(ReportDecision.of(ImportProjectStatus.ACTIVE, start, end, end.plusDays(1)).kind())
                .isEqualTo(Kind.CREATE);
    }
}
