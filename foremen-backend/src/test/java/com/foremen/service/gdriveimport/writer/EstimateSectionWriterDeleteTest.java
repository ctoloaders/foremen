package com.foremen.service.gdriveimport.writer;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.foremen.dao.model.GdriveImportMode;
import com.foremen.service.estimate.CellAiMeta;
import com.foremen.service.gdriveimport.section.DeletePlan;
import com.foremen.service.gdriveimport.section.UnitOutcome;
import com.foremen.service.gdriveimport.writer.EstimateSectionWriter.ImportedLine;
import com.foremen.service.gdriveimport.writer.EstimateSectionWriter.JobRef;

/** FOR-05-04c task 10.2 - delete planning and the natural-key add path of the {@code ESTIMATE} writer. */
class EstimateSectionWriterDeleteTest {

    private static final LocalDateTime FINISHED = LocalDateTime.of(2026, 1, 10, 12, 0);

    private static ImportedLine line(long id, boolean foreign, LocalDateTime updated) {
        return new ImportedLine(id, id * 10, List.of(1L), foreign, updated);
    }

    private static CellAiMeta meta(String origin, String rationale) {
        return new CellAiMeta(origin, null, "CONFIRMED", null, null, rationale, null, null, null);
    }

    @Test
    void uneditedLinesAreDeletedAndEditedOnesKept() {
        List<ImportedLine> lines = List.of(
                line(1, false, FINISHED.minusMinutes(1)),
                line(2, false, FINISHED.plusMinutes(5)),
                line(3, true, FINISHED.minusMinutes(1)));
        List<Long> deleted = new ArrayList<>();
        DeletePlan plan = EstimateSectionWriter.planDelete(lines, 7L, id -> FINISHED, l -> {
            deleted.add(l.lineId());
            return UnitOutcome.SUCCEEDED;
        });

        assertThat(plan.toDelete()).isEqualTo(1);
        assertThat(plan.kept()).isEqualTo(2);
        List<Object> keptIds = plan.keptRecords().stream().map(k -> (Object) k.params().get("id")).toList();
        assertThat(keptIds).containsExactlyInAnyOrder(2L, 3L);
        assertThat(plan.keptRecords()).allMatch(k -> DeletePlan.EDITED_AFTER_IMPORT.equals(k.code()));

        assertThat(plan.deleteUnit().apply(0)).isEqualTo(UnitOutcome.SUCCEEDED);
        assertThat(deleted).containsExactly(1L);
    }

    @Test
    void withoutFinishedBaselineEverythingIsKept() {
        DeletePlan plan = EstimateSectionWriter.planDelete(List.of(line(1, false, FINISHED)), 7L, id -> null,
                l -> UnitOutcome.SUCCEEDED);
        assertThat(plan.toDelete()).isZero();
        assertThat(plan.kept()).isEqualTo(1);
    }

    @Test
    void baselineIsEarliestJobOfNewestWriteChain() {
        JobRef add2 = new JobRef(5L, GdriveImportMode.IMPORT_AND_ADD, FINISHED.plusDays(2));
        JobRef add1 = new JobRef(4L, GdriveImportMode.IMPORT_AND_ADD, FINISHED.plusDays(1));
        JobRef replace = new JobRef(3L, GdriveImportMode.IMPORT_AND_REPLACE, FINISHED);
        JobRef initial = new JobRef(1L, GdriveImportMode.INITIAL_IMPORT, FINISHED.minusDays(5));

        assertThat(EstimateSectionWriter.baselineOf(List.of(add2, add1, replace, initial))).isEqualTo(replace);
        assertThat(EstimateSectionWriter.baselineOf(List.of(initial))).isEqualTo(initial);
        assertThat(EstimateSectionWriter.baselineOf(List.of())).isNull();
    }

    @Test
    void deleteJobEndsTheChain() {
        JobRef add = new JobRef(6L, GdriveImportMode.IMPORT_AND_ADD, FINISHED.plusDays(3));
        JobRef delete = new JobRef(5L, GdriveImportMode.DELETE_IMPORTED, FINISHED.plusDays(2));
        JobRef initial = new JobRef(1L, GdriveImportMode.INITIAL_IMPORT, FINISHED);

        assertThat(EstimateSectionWriter.baselineOf(List.of(add, delete, initial))).isEqualTo(add);
        assertThat(EstimateSectionWriter.baselineOf(List.of(delete, initial))).isNull();
    }

    @Test
    void onlyImportJobCellsCountAsImported() {
        assertThat(EstimateSectionWriter.isImportedCell(
                meta("JOB", "import.sheetRow|sheet=Oferta|row=7|matchBy=CODE"))).isTrue();
        assertThat(EstimateSectionWriter.isImportedCell(meta("JOB", "planner reason"))).isFalse();
        assertThat(EstimateSectionWriter.isImportedCell(
                meta("CHAT", "import.sheetRow|sheet=Oferta|row=7"))).isFalse();
        assertThat(EstimateSectionWriter.isImportedCell(null)).isFalse();
    }

    @Test
    void estimateNaturalKeyIsTheWorkItemId() {
        NaturalKeyIndex<Long> index = new NaturalKeyIndexes.Estimate(List.of(11L, 12L));
        assertThat(index.exists(11L)).isTrue();
        assertThat(index.exists(99L)).isFalse();
    }
}
