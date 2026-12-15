package com.foremen.service.gdriveimport.writer;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import com.foremen.service.gdriveimport.status.ImportProjectStatus;
import com.foremen.service.gdriveimport.writer.NaturalKeyIndexes.WorkReportKey;
import com.foremen.service.gdriveimport.writer.ReportDecision.Kind;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Tag;

/**
 * Property 15 (FOR-05-04c): a work report is created exactly for an active import and a past stage, with the
 * stage period; a second run over an index holding the first run's keys creates nothing.
 *
 * <p>Feature: FOR-05-04c-gdrive-import-scripts-and-section-actions, Property 15
 *
 * <p><b>Validates: Requirements 30.1, 30.2, 30.3, 30.4, 30.5, 30.7, 30.8</b>
 */
@Tag("Feature: FOR-05-04c-gdrive-import-scripts-and-section-actions, Property 15")
class ReportDecisionPropertyTest {

    private static final LocalDate BASE = LocalDate.of(2025, 1, 1);

    record Input(ImportProjectStatus status, LocalDate start, LocalDate end, LocalDate reference) {
    }

    record Line(Long workerId, Long workItemId, Input input) {
    }

    @Provide
    Arbitrary<LocalDate> optionalDate() {
        return Arbitraries.integers().between(0, 60).map(BASE::plusDays).injectNull(0.2);
    }

    @Provide
    Arbitrary<Input> inputs() {
        return Combinators.combine(Arbitraries.of(ImportProjectStatus.class), optionalDate(), optionalDate(),
                Arbitraries.integers().between(0, 60).map(BASE::plusDays))
                .as(Input::new);
    }

    @Provide
    Arbitrary<List<Line>> lines() {
        Arbitrary<Line> line = Combinators.combine(Arbitraries.longs().between(1, 4),
                Arbitraries.longs().between(1, 4), inputs()).as(Line::new);
        return line.list().ofMaxSize(15);
    }

    private static ReportDecision decide(Input i) {
        return ReportDecision.of(i.status(), i.start(), i.end(), i.reference());
    }

    @Property(tries = 500)
    void createExactlyForActiveAndPastStageWithStagePeriod(@ForAll("inputs") Input i) {
        ReportDecision d = decide(i);
        boolean datesPresent = i.start() != null && i.end() != null;
        boolean active = i.status() == ImportProjectStatus.ACTIVE;

        if (i.status() == ImportProjectStatus.DRAFT) {
            assertThat(d.kind()).isEqualTo(Kind.DRAFT_SKIP);
        } else if (!datesPresent) {
            assertThat(d.kind()).isEqualTo(Kind.NO_STAGE_DATES);
        } else if (i.end().isBefore(i.reference())) {
            assertThat(d.kind()).isEqualTo(Kind.CREATE);
        } else {
            assertThat(d.kind()).isEqualTo(Kind.DEFER_NOT_PAST);
        }

        boolean expectCreate = active && datesPresent && i.end().isBefore(i.reference());
        assertThat(d.kind() == Kind.CREATE).isEqualTo(expectCreate);
        if (d.kind() == Kind.CREATE) {
            assertThat(d.from()).isEqualTo(i.start());
            assertThat(d.to()).isEqualTo(i.end());
        } else {
            assertThat(d.from()).isNull();
            assertThat(d.to()).isNull();
        }
    }

    @Property(tries = 500)
    void aStageRunningOnTheReferenceDateIsDeferred(@ForAll("inputs") Input i) {
        if (i.status() == ImportProjectStatus.ACTIVE && i.start() != null && i.end() != null
                && !i.start().isAfter(i.reference()) && !i.end().isBefore(i.reference())) {
            assertThat(decide(i).kind()).isEqualTo(Kind.DEFER_NOT_PAST);
        }
    }

    @Property(tries = 300)
    void secondRunWithTheSameReferenceDateCreatesNoReport(@ForAll("lines") List<Line> lines) {
        List<WorkReportKey> firstRunKeys = new ArrayList<>();
        for (Line l : lines) {
            ReportDecision d = decide(l.input());
            if (d.kind() == Kind.CREATE) {
                firstRunKeys.add(new WorkReportKey(l.workerId(), l.workItemId(), d.from(), d.to()));
            }
        }
        NaturalKeyIndex<WorkReportKey> index = new NaturalKeyIndexes.WorkReports(firstRunKeys);

        int createdSecondRun = 0;
        for (Line l : lines) {
            ReportDecision d = decide(l.input());
            if (d.kind() == Kind.CREATE
                    && !index.exists(new WorkReportKey(l.workerId(), l.workItemId(), d.from(), d.to()))) {
                createdSecondRun++;
            }
        }
        assertThat(createdSecondRun).isZero();
    }
}
