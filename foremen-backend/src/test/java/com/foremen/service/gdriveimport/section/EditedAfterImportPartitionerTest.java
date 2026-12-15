package com.foremen.service.gdriveimport.section;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

class EditedAfterImportPartitionerTest {

    private static final LocalDateTime T = LocalDateTime.of(2026, 1, 1, 12, 0);

    private record Rec(String name, Long jobId, LocalDateTime updated) {
    }

    @Test
    void boundaryAndOrdering() {
        assertThat(EditedAfterImportPartitioner.isEditedAfterImport(T, T)).isFalse();
        assertThat(EditedAfterImportPartitioner.isEditedAfterImport(T, T.minusSeconds(1))).isFalse();
        assertThat(EditedAfterImportPartitioner.isEditedAfterImport(T, T.plusNanos(1000))).isTrue();
        assertThat(EditedAfterImportPartitioner.isEditedAfterImport(T, null)).isFalse();
        assertThat(EditedAfterImportPartitioner.isEditedAfterImport(null, T)).isTrue();
    }

    @Test
    void comparesEachRecordAgainstItsOwnJobAndSkipsUntagged() {
        Rec a = new Rec("a", 1L, T.plusHours(1));   // job 1 finished at T -> edited
        Rec b = new Rec("b", 2L, T.plusHours(1));   // job 2 finished at T+2h -> not edited
        Rec c = new Rec("c", null, T.plusDays(1));  // untagged -> dropped
        Rec d = new Rec("d", 3L, T);                // unknown job -> kept
        var p = EditedAfterImportPartitioner.partition(List.of(a, b, c, d), Rec::jobId, Rec::updated,
                id -> id == 1L ? T : id == 2L ? T.plusHours(2) : null);
        assertThat(p.toDelete()).containsExactly(b);
        assertThat(p.kept()).containsExactly(a, d);
    }

    @Test
    void deletePlanDerivesKeptCountAndCopiesRecords() {
        var kept = DeletePlan.KeptRecord.editedAfterImport("Room", 5L);
        DeletePlan plan = DeletePlan.of(2, List.of(kept), i -> UnitOutcome.SKIPPED);
        assertThat(plan.kept()).isEqualTo(1);
        assertThat(plan.toDelete()).isEqualTo(2);
        assertThat(kept.code()).isEqualTo(DeletePlan.EDITED_AFTER_IMPORT);
        assertThat(kept.params().get("entityType")).isEqualTo("Room");
        assertThat(kept.params().get("id")).isEqualTo(5L);
        assertThat(DeletePlan.empty().keptRecords()).isEmpty();
    }
}
