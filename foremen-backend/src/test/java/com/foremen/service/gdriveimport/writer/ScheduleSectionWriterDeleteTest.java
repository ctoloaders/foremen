package com.foremen.service.gdriveimport.writer;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.foremen.service.gdriveimport.section.DeletePlan;
import com.foremen.service.gdriveimport.section.UnitOutcome;
import com.foremen.service.gdriveimport.writer.NaturalKeyIndexes.AssignmentItem;
import com.foremen.service.gdriveimport.writer.NaturalKeyIndexes.BarItem;
import com.foremen.service.gdriveimport.writer.ScheduleSectionWriter.DeleteUnit;
import com.foremen.service.gdriveimport.writer.ScheduleSectionWriter.TaggedRow;

/**
 * FOR-05-04c task 10.6 - delete planning and the natural-key add path of the {@code SCHEDULE} writer.
 *
 * <p>Validates: Requirements 12.1, 13.2, 16.1, 17.2, 17.3
 */
class ScheduleSectionWriterDeleteTest {

    private static final LocalDateTime FINISHED = LocalDateTime.of(2026, 1, 10, 12, 0);

    @Test
    void uneditedRowsAreDeletedAssignmentsFirstAndEditedOnesKept() {
        List<TaggedRow> assignments = List.of(
                new TaggedRow(1L, 7L, FINISHED.minusMinutes(1)),
                new TaggedRow(2L, 7L, FINISHED.plusMinutes(5)));
        List<TaggedRow> bars = List.of(
                new TaggedRow(10L, 7L, FINISHED.minusMinutes(1)),
                new TaggedRow(11L, 7L, FINISHED.plusMinutes(1)),
                new TaggedRow(12L, null, FINISHED.plusMinutes(1)));
        List<DeleteUnit> done = new ArrayList<>();
        DeletePlan plan = ScheduleSectionWriter.planDelete(assignments, bars, id -> FINISHED, u -> {
            done.add(u);
            return UnitOutcome.SUCCEEDED;
        });

        assertThat(plan.toDelete()).isEqualTo(2);
        assertThat(plan.kept()).isEqualTo(2);
        assertThat(plan.keptRecords()).allMatch(k -> DeletePlan.EDITED_AFTER_IMPORT.equals(k.code()));
        assertThat(plan.keptRecords().stream().map(k -> (Object) k.params().get("entityType")).toList())
                .containsExactly(ScheduleSectionWriter.ENTITY_ASSIGNMENT, ScheduleSectionWriter.ENTITY_BAR);
        assertThat(plan.keptRecords().stream().map(k -> (Object) k.params().get("id")).toList())
                .containsExactly(2L, 11L);
        plan.deleteUnit().apply(0);
        plan.deleteUnit().apply(1);
        assertThat(done).containsExactly(new DeleteUnit(true, 1L), new DeleteUnit(false, 10L));
    }

    @Test
    void withoutFinishedBaselineEverythingIsKept() {
        DeletePlan plan = ScheduleSectionWriter.planDelete(List.of(new TaggedRow(1L, 7L, FINISHED)),
                List.of(new TaggedRow(2L, 7L, FINISHED)), id -> null, u -> UnitOutcome.SUCCEEDED);
        assertThat(plan.toDelete()).isZero();
        assertThat(plan.kept()).isEqualTo(2);
    }

    @Test
    void scheduleNaturalKeysAreBarCategoryAndBarMember() {
        NaturalKeyIndex<NaturalKeyIndexes.ScheduleItem> index = new NaturalKeyIndexes.Schedule(
                List.of(new AssignmentItem(5L, 9L), new AssignmentItem(6L, null)));
        assertThat(index.exists(new BarItem(5L))).isTrue();
        assertThat(index.exists(new BarItem(6L))).isTrue();
        assertThat(index.exists(new BarItem(7L))).isFalse();
        assertThat(index.exists(new AssignmentItem(5L, 9L))).isTrue();
        assertThat(index.exists(new AssignmentItem(5L, 8L))).isFalse();
        assertThat(index.exists(new AssignmentItem(6L, 9L))).isFalse();
    }
}
