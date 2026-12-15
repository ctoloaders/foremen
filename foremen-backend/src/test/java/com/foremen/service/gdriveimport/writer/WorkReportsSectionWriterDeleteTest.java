package com.foremen.service.gdriveimport.writer;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.foremen.service.gdriveimport.section.DeletePlan;
import com.foremen.service.gdriveimport.section.UnitOutcome;
import com.foremen.service.gdriveimport.writer.NaturalKeyIndexes.WorkReportKey;
import com.foremen.service.gdriveimport.writer.WorkReportsSectionWriter.TaggedReport;

/** FOR-05-04c task 10.7 - delete planning and the natural key of the {@code WORK_REPORTS} writer. */
class WorkReportsSectionWriterDeleteTest {

    private static final LocalDateTime FINISHED = LocalDateTime.of(2026, 1, 10, 12, 0);

    @Test
    void uneditedReportsAreDeletedAndEditedOnesKept() {
        List<TaggedReport> reports = List.of(
                new TaggedReport(1L, 7L, FINISHED.minusMinutes(1)),
                new TaggedReport(2L, 7L, FINISHED.plusMinutes(5)));
        List<Long> deleted = new ArrayList<>();
        DeletePlan plan = WorkReportsSectionWriter.planDelete(reports, id -> FINISHED, deleted::add);

        assertThat(plan.toDelete()).isEqualTo(1);
        assertThat(plan.kept()).isEqualTo(1);
        assertThat(plan.keptRecords().get(0).code()).isEqualTo(DeletePlan.EDITED_AFTER_IMPORT);
        assertThat(plan.keptRecords().get(0).params().get("id")).isEqualTo(2L);
        assertThat(plan.keptRecords().get(0).params().get("entityType"))
                .isEqualTo(WorkReportsSectionWriter.ENTITY_TYPE);
        assertThat(plan.deleteUnit().apply(0)).isEqualTo(UnitOutcome.SUCCEEDED);
        assertThat(deleted).containsExactly(1L);
    }

    @Test
    void untaggedReportsAreNeverCandidates() {
        DeletePlan plan = WorkReportsSectionWriter.planDelete(List.of(new TaggedReport(1L, null, FINISHED)),
                id -> FINISHED, id -> { });
        assertThat(plan.toDelete()).isZero();
        assertThat(plan.kept()).isZero();
    }

    @Test
    void naturalKeyMatchesWorkerWorkItemAndPeriod() {
        LocalDate from = LocalDate.of(2026, 3, 1);
        LocalDate to = LocalDate.of(2026, 3, 5);
        NaturalKeyIndexes.WorkReports index = new NaturalKeyIndexes.WorkReports(
                List.of(new WorkReportKey(1L, 2L, from, to)));
        assertThat(index.exists(new WorkReportKey(1L, 2L, from, to))).isTrue();
        assertThat(index.exists(new WorkReportKey(1L, 2L, from, to.plusDays(1)))).isFalse();
        assertThat(index.exists(new WorkReportKey(3L, 2L, from, to))).isFalse();
    }
}
