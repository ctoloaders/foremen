package com.foremen.service.gdriveimport.writer;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.transaction.PlatformTransactionManager;

import com.foremen.dao.EstimateAmendmentDao;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.model.AmendmentStatus;
import com.foremen.dao.model.EstimateAmendmentEntity;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.service.execution.amendment.AmendmentService;
import com.foremen.service.gdriveimport.section.DeletePlan;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.UnitOutcome;
import java.time.LocalDateTime;
import java.util.Optional;

import com.foremen.dao.model.ChangeType;
import com.foremen.service.gdriveimport.parse.ParseModel.Annex;
import com.foremen.service.gdriveimport.parse.ParseModel.AnnexLine;
import com.foremen.service.gdriveimport.writer.AnnexSectionWriter.Part;
import com.foremen.service.gdriveimport.writer.AnnexSectionWriter.Placement;

/**
 * FOR-05-04b task 4.5 - the pure rules of the annex writer: the active-block filter, the amount of a block, the
 * sum check and the placement of a signed quantity against the estimate.
 *
 * <p>Validates: Requirements 6.7, 6.8, 6.9, 6.10
 */
class AnnexSectionWriterTest {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static AnnexLine line(String qty, String price, String value) {
        return new AnnexLine("1.01", "n", "n", "m2", qty == null ? null : d(qty), price == null ? null : d(price),
                value == null ? null : d(value), null, 10);
    }

    private static Map<Long, BigDecimal> baseline(Object... roomAndQty) {
        Map<Long, BigDecimal> m = new LinkedHashMap<>();
        for (int i = 0; i < roomAndQty.length; i += 2) {
            m.put((Long) roomAndQty[i], d((String) roomAndQty[i + 1]));
        }
        return m;
    }

    @Test
    void zeroLinesAreNotLines() {
        Annex annex = new Annex(4, null, false, d("3788.95"), List.of(line("0", "5", "0"), line(null, null, null)));
        assertThat(AnnexSectionWriter.nonZeroLines(annex)).isEmpty();
        assertThat(AnnexSectionWriter.amountOf(annex, List.of())).isEqualByComparingTo("3788.95");
    }

    @Test
    void amountOfABlockWithoutADeclaredSumIsTheSumOfItsLines() {
        Annex annex = new Annex(2, LocalDate.of(2026, 1, 5), false, d("0"),
                List.of(line("2", "10", "20"), line("-1", "5", "-5")));
        assertThat(AnnexSectionWriter.amountOf(annex, AnnexSectionWriter.nonZeroLines(annex)))
                .isEqualByComparingTo("15");
    }

    @Test
    void declaredSumAgainstTheSumOfLines() {
        List<AnnexLine> lines = List.of(line("2", "10", "20"), line("-1", "5", "-5"));
        BigDecimal tol = d("1.00");
        assertThat(AnnexSectionWriter.sumsMatch(new Annex(1, null, true, d("15.50"), lines), lines, tol)).isTrue();
        assertThat(AnnexSectionWriter.sumsMatch(new Annex(1, null, true, d("17"), lines), lines, tol)).isFalse();
        assertThat(AnnexSectionWriter.sumsMatch(new Annex(1, null, true, null, lines), lines, tol)).isTrue();
    }

    @Test
    void unitPriceIsPositiveAlsoForANegativeLine() {
        assertThat(AnnexSectionWriter.unitPrice(line("-1", "536.25", "-536.25"))).isEqualByComparingTo("536.25");
        assertThat(AnnexSectionWriter.unitPrice(line("-4", null, "-100"))).isEqualByComparingTo("25");
        assertThat(AnnexSectionWriter.unitPrice(line("2", null, null))).isNull();
    }

    @Test
    void positiveQuantityGoesToTheRoomWithTheLargestEstimateQuantity() {
        Placement p = AnnexSectionWriter.place(d("3"), baseline(1L, "2", 2L, "9", 3L, "9"), 1L);
        assertThat(p.parts()).containsExactly(new Part(2L, d("3.0000"), ChangeType.VOLUME_CHANGE));
        assertThat(p.toFirstRoom()).isFalse();
        assertThat(p.unplaced()).isEqualByComparingTo("0");
    }

    @Test
    void positiveQuantityOfAWorkNotOnTheEstimateIsAnAdditionalWorkInTheFirstRoom() {
        Placement p = AnnexSectionWriter.place(d("1.5"), Map.of(), 7L);
        assertThat(p.parts()).containsExactly(new Part(7L, d("1.5000"), ChangeType.ADDITIONAL_WORK));
        assertThat(p.toFirstRoom()).isTrue();
    }

    @Test
    void negativeQuantityIsTakenFromTheRoomsLargestFirstAndNeverExceedsARoom() {
        Placement p = AnnexSectionWriter.place(d("-79.4"), baseline(1L, "30", 2L, "50", 3L, "10"), 1L);
        assertThat(p.parts()).containsExactly(
                new Part(2L, d("-50.0000"), ChangeType.VOLUME_CHANGE),
                new Part(1L, d("-29.4000"), ChangeType.VOLUME_CHANGE));
        assertThat(p.unplaced()).isEqualByComparingTo("0");
        BigDecimal total = p.parts().stream().map(Part::delta).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(total).isEqualByComparingTo("-79.4");
    }

    @Test
    void negativeQuantityBeyondTheEstimateLeavesTheRestUnplaced() {
        Placement p = AnnexSectionWriter.place(d("-10"), baseline(1L, "4", 2L, "3"), 1L);
        assertThat(p.parts()).hasSize(2);
        assertThat(p.unplaced()).isEqualByComparingTo("3");
        Placement none = AnnexSectionWriter.place(d("-1"), Map.of(), 1L);
        assertThat(none.parts()).isEmpty();
        assertThat(none.unplaced()).isEqualByComparingTo("1");
    }

    // ------------------------------------------------------------------ FOR-05-04c task 10.4

    private static final LocalDateTime FINISHED = LocalDateTime.of(2026, 3, 1, 12, 0);

    private static EstimateAmendmentEntity amendment(long id, Long jobId, String section, LocalDateTime updated,
                                                     AmendmentStatus status) {
        EstimateAmendmentEntity a = new EstimateAmendmentEntity();
        a.setId(id);
        a.setImportJobId(jobId);
        a.setImportSectionCode(section);
        a.setUpdatedDate(updated);
        a.setStatus(status);
        a.setEffectiveDate(LocalDate.of(2026, 2, 1));
        return a;
    }

    private static SectionContext context() {
        SectionContext context = Mockito.mock(SectionContext.class);
        Mockito.when(context.projectId()).thenReturn(7L);
        Mockito.when(context.jobId()).thenReturn(99L);
        return context;
    }

    @Test
    void deleteRemovesUneditedTaggedAnnexesAndKeepsEditedOnes() {
        EstimateAmendmentDao amendmentDao = Mockito.mock(EstimateAmendmentDao.class);
        GdriveImportJobDao jobDao = Mockito.mock(GdriveImportJobDao.class);
        AmendmentService amendmentService = Mockito.mock(AmendmentService.class);
        GdriveImportJobEntity job = Mockito.mock(GdriveImportJobEntity.class);
        Mockito.when(job.getFinishedAt()).thenReturn(FINISHED);
        Mockito.when(jobDao.findById(5L)).thenReturn(Optional.of(job));
        EstimateAmendmentEntity unedited = amendment(1, 5L, "ANNEXES", FINISHED.minusMinutes(1),
                AmendmentStatus.EFFECTIVE);
        EstimateAmendmentEntity edited = amendment(2, 5L, "ANNEXES", FINISHED.plusMinutes(1),
                AmendmentStatus.EFFECTIVE);
        EstimateAmendmentEntity manual = amendment(3, null, null, FINISHED.minusDays(1), AmendmentStatus.EFFECTIVE);
        EstimateAmendmentEntity otherSection = amendment(4, 5L, "ROOMS", FINISHED.minusDays(1),
                AmendmentStatus.EFFECTIVE);
        Mockito.when(amendmentDao.findByProjectIdOrderBySeqNoAsc(7L))
                .thenReturn(List.of(unedited, edited, manual, otherSection));
        Mockito.when(amendmentDao.findById(1L)).thenReturn(Optional.of(unedited));

        AnnexSectionWriter writer = new AnnexSectionWriter(amendmentService, null, null, null, null, null,
                amendmentDao, jobDao, null, null,
                Mockito.mock(PlatformTransactionManager.class));
        DeletePlan plan = writer.delete(context());

        assertThat(plan.toDelete()).isEqualTo(1);
        assertThat(plan.kept()).isEqualTo(1);
        assertThat(plan.keptRecords()).singleElement().satisfies(k -> {
            assertThat(k.code()).isEqualTo(DeletePlan.EDITED_AFTER_IMPORT);
            assertThat(k.params().get("entityType")).isEqualTo(AnnexSectionWriter.ENTITY_TYPE);
            assertThat(k.params().get("id")).isEqualTo(2L);
        });
        Mockito.verifyNoInteractions(amendmentService);

        assertThat(plan.deleteUnit().apply(0)).isEqualTo(UnitOutcome.SUCCEEDED);
        // An imported annex is EFFECTIVE: it is reopened, then deleted through AmendmentService.
        assertThat(unedited.getStatus()).isEqualTo(AmendmentStatus.OPEN);
        assertThat(unedited.getEffectiveDate()).isNull();
        Mockito.verify(amendmentService).deleteAmendment(1L);
        Mockito.verifyNoMoreInteractions(amendmentService);
    }

    @Test
    void deleteOfATaggedAnnexWhoseJobHasNoFinishTimeKeepsIt() {
        EstimateAmendmentDao amendmentDao = Mockito.mock(EstimateAmendmentDao.class);
        GdriveImportJobDao jobDao = Mockito.mock(GdriveImportJobDao.class);
        Mockito.when(jobDao.findById(5L)).thenReturn(Optional.empty());
        Mockito.when(amendmentDao.findByProjectIdOrderBySeqNoAsc(7L)).thenReturn(
                List.of(amendment(1, 5L, "ANNEXES", FINISHED.minusDays(1), AmendmentStatus.EFFECTIVE)));
        AnnexSectionWriter writer = new AnnexSectionWriter(Mockito.mock(AmendmentService.class), null, null, null,
                null, null, amendmentDao, jobDao, null, null,
                Mockito.mock(PlatformTransactionManager.class));
        DeletePlan plan = writer.delete(context());
        assertThat(plan.toDelete()).isZero();
        assertThat(plan.kept()).isEqualTo(1);
    }

    @Test
    void naturalKeyIndexMatchesTheAnnexNumberOfAnImportedNote() {
        var index = new NaturalKeyIndexes.Annexes(List.of("Dodatkowe: annex 2"));
        assertThat(index.exists(new Annex(2, null, true, null, List.of()))).isTrue();
        assertThat(index.exists(new Annex(3, null, true, null, List.of()))).isFalse();
    }
}
