package com.foremen.service.gdriveimport.writer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.dao.EstimateAmendmentDao;
import com.foremen.dao.EstimateDao;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.GdriveImportSectionDao;
import com.foremen.dao.OfferDao;
import com.foremen.dao.PaymentScheduleDao;
import com.foremen.dao.PaymentTrancheDao;
import com.foremen.dao.PaymentTransactionDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.RoomDao;
import com.foremen.dao.WorkItemDao;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.GdriveImportMode;
import com.foremen.dao.model.OfferEntity;
import com.foremen.dao.model.OfferStatus;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectStatus;
import com.foremen.dao.model.RoomEntity;
import com.foremen.service.execution.amendment.AmendmentService;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.ImportLifecycleService;
import com.foremen.service.gdriveimport.action.ImportedDataProbe;
import com.foremen.service.gdriveimport.action.SectionActionGuard;
import com.foremen.service.gdriveimport.action.SectionActionRules;
import com.foremen.service.gdriveimport.action.SectionActionRules.Verdict;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel.Annex;
import com.foremen.service.gdriveimport.parse.ParseModel.AnnexLine;
import com.foremen.service.gdriveimport.parse.ParseModel.DodatkoweData;
import com.foremen.service.gdriveimport.parse.ParseModel.ParseData;
import com.foremen.service.gdriveimport.parse.ParseModel.Payment;
import com.foremen.service.gdriveimport.parse.ParseModel.PaymentAmounts;
import com.foremen.service.gdriveimport.parse.ParseModel.RozliczenieData;
import com.foremen.service.gdriveimport.parse.ParseOutcome;
import com.foremen.service.gdriveimport.parse.ParseResult;
import com.foremen.service.gdriveimport.report.ImportReportBuilder;
import com.foremen.service.gdriveimport.report.ReportCodes;
import com.foremen.service.gdriveimport.section.ParseCache;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionProgress;
import com.foremen.service.gdriveimport.section.SectionWriter.Checkpoint;
import com.foremen.service.gdriveimport.status.ImportProjectStatus;
import com.foremen.service.gdriveimport.status.ImportProjectStatusResolver;
import com.foremen.service.payment.ManualSchedulerService;
import com.foremen.service.payment.PaymentScheduleService;
import com.foremen.service.payment.ReconciliationService;

import jakarta.persistence.EntityManager;

/**
 * FOR-05-04c task 22.5 - the behaviour of the offer, annex and payments sections by import project status
 * (design H3), the legacy {@code NULL} status, the unchanged Requirement 15 decision table and the draft guard.
 *
 * <p><b>Validates: Requirements 27.9, 28.1, 28.2, 28.3, 28.4, 28.7, 28.8</b>
 */
class ImportStatusBehaviourTest {

    private static final Long JOB = 7L;
    private static final Long PROJECT = 3L;

    private final Map<ParseGroup, ParseOutcome> groups = new EnumMap<>(ParseGroup.class);
    private final GdriveImportJobDao jobDao = mock(GdriveImportJobDao.class);
    private final ProjectDao projectDao = mock(ProjectDao.class);
    private final PlatformTransactionManager txm = mock(PlatformTransactionManager.class);
    private SectionContext ctx;

    @BeforeEach
    void setUp() {
        when(txm.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        ParseCache cache = ParseCache.ofOutcomes(g -> {
            ParseOutcome o = groups.get(g);
            if (o == null) {
                throw new IllegalStateException("group failed: " + g);
            }
            return o;
        });
        ctx = new SectionContext(JOB, PROJECT, 1L, null, cache, new SectionProgress(s -> { }, 20),
                new ImportReportBuilder(), () -> false);
    }

    private void put(ParseGroup g, ParseData data) {
        groups.put(g, ParseOutcome.unchecked(new ParseResult(g, 1, true, data, List.of())));
    }

    private static ImportProjectStatusResolver resolverOf(ImportProjectStatus status) {
        ImportProjectStatusResolver resolver = mock(ImportProjectStatusResolver.class);
        when(resolver.forJob(any(Long.class))).thenReturn(status);
        return resolver;
    }

    /** A real resolver over a stored initial-import job whose status column is {@code stored}. */
    private ImportProjectStatusResolver storedResolver(String stored) {
        GdriveImportJobEntity job = new GdriveImportJobEntity();
        job.setEffectiveMode(GdriveImportMode.INITIAL_IMPORT);
        job.setImportProjectStatus(stored);
        when(jobDao.findById(JOB)).thenReturn(Optional.of(job));
        return new ImportProjectStatusResolver(jobDao, projectDao);
    }

    private static List<Checkpoint> notApplicable(List<Checkpoint> all) {
        return all.stream().filter(c -> "NOT_APPLICABLE".equals(c.result())).toList();
    }

    // ------------------------------------------------------------------ OFFER

    private OfferSectionWriter offerWriter(ImportLifecycleService lifecycle, ImportProjectStatusResolver resolver) {
        when(jobDao.findById(JOB)).thenReturn(Optional.of(initialJob()));
        return new OfferSectionWriter(lifecycle, mock(OfferDao.class), projectDao, jobDao,
                mock(EntityManager.class), resolver, txm);
    }

    private static GdriveImportJobEntity initialJob() {
        GdriveImportJobEntity job = new GdriveImportJobEntity();
        job.setEffectiveMode(GdriveImportMode.INITIAL_IMPORT);
        return job;
    }

    @Test
    void draftOfferHasNoUnitsCreatesNothingAndReportsNotApplicable() {
        ImportLifecycleService lifecycle = mock(ImportLifecycleService.class);
        OfferSectionWriter writer = offerWriter(lifecycle, resolverOf(ImportProjectStatus.DRAFT));

        OfferSectionWriter.Plan plan = writer.parse(ctx);

        assertThat(plan.draft()).isTrue();
        assertThat(writer.total(plan)).isZero();
        List<Checkpoint> checkpoints = writer.checkpoints(ctx, plan);
        assertThat(checkpoints).extracting(Checkpoint::code).containsExactly(
                OfferSectionWriter.CHECKPOINT_OFFER_CREATED, OfferSectionWriter.CHECKPOINT_OFFER_APPROVED,
                OfferSectionWriter.CHECKPOINT_PROJECT_ACTIVE);
        assertThat(notApplicable(checkpoints)).hasSize(3);
        verifyNoInteractions(lifecycle);
    }

    @Test
    void activeOfferKeepsTheTwoUnits() {
        OfferSectionWriter writer = offerWriter(mock(ImportLifecycleService.class),
                resolverOf(ImportProjectStatus.ACTIVE));
        OfferSectionWriter.Plan plan = writer.parse(ctx);
        assertThat(plan.draft()).isFalse();
        assertThat(writer.total(plan)).isEqualTo(2);
    }

    @Test
    void legacyJobWithNullStatusReadsActiveInTheOfferWriter() {
        OfferSectionWriter writer = offerWriter(mock(ImportLifecycleService.class), storedResolver(null));
        OfferSectionWriter.Plan plan = writer.parse(ctx);
        assertThat(plan.draft()).isFalse();
        assertThat(writer.total(plan)).isEqualTo(2);
    }

    @Test
    void storedDraftIsReadByTheRealResolverAndLegacyValuesReadActive() {
        assertThat(storedResolver("DRAFT").forJob(JOB)).isEqualTo(ImportProjectStatus.DRAFT);
        assertThat(storedResolver("ACTIVE").forJob(JOB)).isEqualTo(ImportProjectStatus.ACTIVE);
        assertThat(storedResolver(null).forJob(JOB)).isEqualTo(ImportProjectStatus.ACTIVE);
        assertThat(ImportProjectStatusResolver.fromStored("  ")).isEqualTo(ImportProjectStatus.ACTIVE);
    }

    // ------------------------------------------------------------------ ANNEXES

    private AnnexSectionWriter annexWriter(ImportProjectStatusResolver resolver) {
        RoomDao roomDao = mock(RoomDao.class);
        RoomEntity room = mock(RoomEntity.class);
        when(room.getId()).thenReturn(10L);
        when(room.getLabel()).thenReturn("Salon");
        when(roomDao.findByProjectId(PROJECT)).thenReturn(List.of(room));
        return new AnnexSectionWriter(mock(AmendmentService.class), mock(ImportLifecycleService.class),
                mock(EstimateDao.class), roomDao, mock(WorkItemDao.class), projectDao,
                mock(EstimateAmendmentDao.class), jobDao, mock(GdriveImportProperties.class), resolver, txm);
    }

    private void oneActiveAnnex() {
        AnnexLine line = new AnnexLine("1.01", "n", "n", "m2", new BigDecimal("2"), new BigDecimal("10"),
                new BigDecimal("20"), null, 12);
        put(ParseGroup.DODATKOWE, new DodatkoweData(List.of(
                new Annex(1, LocalDate.of(2026, 2, 1), Boolean.TRUE, new BigDecimal("20"), List.of(line)))));
    }

    @Test
    void draftAnnexesAreReportedWithTheirSumAndNotWritten() {
        oneActiveAnnex();
        AnnexSectionWriter writer = annexWriter(resolverOf(ImportProjectStatus.DRAFT));

        AnnexSectionWriter.Plan plan = writer.parse(ctx);

        assertThat(writer.total(plan)).isZero();
        var entries = ctx.report().build().lists().get(ReportCodes.ANNEX_SKIPPED_DRAFT_PROJECT);
        assertThat(entries).hasSize(1);
        @SuppressWarnings("unchecked")
        Map<String, Object> params = (Map<String, Object>) entries.get(0).get("params");
        assertThat(params.get("no")).isEqualTo(1);
        assertThat(new BigDecimal(params.get("sum").toString())).isEqualByComparingTo("20");
        List<Checkpoint> checkpoints = writer.checkpoints(ctx, plan);
        assertThat(notApplicable(checkpoints)).extracting(Checkpoint::code).containsExactlyInAnyOrder(
                AnnexSectionWriter.CHECKPOINT_CREATED, AnnexSectionWriter.CHECKPOINT_SUMS,
                AnnexSectionWriter.CHECKPOINT_TOTAL);
    }

    @Test
    void activeAnnexIsPlannedAsAUnitAndNotReportedAsSkipped() {
        oneActiveAnnex();
        AnnexSectionWriter writer = annexWriter(resolverOf(ImportProjectStatus.ACTIVE));
        AnnexSectionWriter.Plan plan = writer.parse(ctx);
        assertThat(writer.total(plan)).isEqualTo(1);
        assertThat(ctx.report().build().lists()).doesNotContainKey(ReportCodes.ANNEX_SKIPPED_DRAFT_PROJECT);
    }

    @Test
    void legacyJobWithNullStatusPlansTheAnnex() {
        oneActiveAnnex();
        AnnexSectionWriter writer = annexWriter(storedResolver(null));
        assertThat(writer.total(writer.parse(ctx))).isEqualTo(1);
    }

    // ------------------------------------------------------------------ PAYMENTS

    private PaymentsSectionWriter paymentsWriter(ImportProjectStatusResolver resolver) {
        when(jobDao.findById(JOB)).thenReturn(Optional.of(initialJob()));
        return new PaymentsSectionWriter(mock(PaymentScheduleService.class), mock(ManualSchedulerService.class),
                mock(ReconciliationService.class), projectDao, mock(GdriveImportProperties.class),
                mock(PaymentScheduleDao.class), mock(PaymentTrancheDao.class), mock(PaymentTransactionDao.class),
                jobDao, mock(GdriveImportSectionDao.class), mock(EntityManager.class), resolver, txm);
    }

    private static Payment planned(String label, String total, int row) {
        return new Payment(label, new PaymentAmounts(null, null, null, null, new BigDecimal(total)),
                Boolean.FALSE, LocalDate.of(2026, 1, 5), null, null, row);
    }

    private static Payment paidOnly(String label, int row) {
        return new Payment(label, null, Boolean.TRUE, null, null, null, row);
    }

    private static Payment neither(String label, int row) {
        return new Payment(label, new PaymentAmounts(null, null, null, null, BigDecimal.ZERO), Boolean.FALSE,
                null, BigDecimal.ZERO, null, row);
    }

    private PaymentsSectionWriter.Plan parsePayments(ImportProjectStatus status, Payment... rows) {
        put(ParseGroup.ROZLICZENIE, new RozliczenieData(null, List.of(rows)));
        return paymentsWriter(resolverOf(status)).parse(ctx);
    }

    @Test
    void draftPaymentsWithPlannedRowsOnlyAreImported() {
        PaymentsSectionWriter.Plan plan = parsePayments(ImportProjectStatus.DRAFT, planned("Zaliczka 1", "1000", 5),
                neither("Pusty", 6));
        assertThat(plan.draftSkipped()).isFalse();
        assertThat(plan.items()).hasSize(2);
        assertThat(ctx.report().build().lists()).doesNotContainKey(ReportCodes.PAYMENT_SKIPPED_DRAFT_PROJECT);
    }

    @Test
    void draftPaymentsWithPlanPercentageOnlyAreImported() {
        Payment pct = new Payment("Etap", null, Boolean.FALSE, null, new BigDecimal("30"), null, 5);
        assertThat(parsePayments(ImportProjectStatus.DRAFT, pct).draftSkipped()).isFalse();
    }

    @Test
    void draftPaymentsWithPaidRowsOnlyAreImported() {
        PaymentsSectionWriter.Plan plan = parsePayments(ImportProjectStatus.DRAFT, paidOnly("Zaliczka", 5));
        assertThat(plan.draftSkipped()).isFalse();
        assertThat(plan.items()).hasSize(1);
        assertThat(ctx.report().build().lists()).doesNotContainKey(ReportCodes.PAYMENT_SKIPPED_DRAFT_PROJECT);
    }

    @Test
    void draftPaymentsWithAPaidAmountAreImported() {
        Payment paidAmount = new Payment("Zaliczka", null, new BigDecimal("500"), null, null, null, 5);
        assertThat(parsePayments(ImportProjectStatus.DRAFT, paidAmount).draftSkipped()).isFalse();
    }

    @Test
    void draftPaymentsWithNeitherPlannedNorPaidAreSkippedWithAReasonAndZeroUnits() {
        PaymentsSectionWriter.Plan plan = parsePayments(ImportProjectStatus.DRAFT, neither("Pusty", 5));

        assertThat(plan.draftSkipped()).isTrue();
        assertThat(plan.items()).isEmpty();
        var entries = ctx.report().build().lists().get(ReportCodes.PAYMENT_SKIPPED_DRAFT_PROJECT);
        assertThat(entries).hasSize(1);
        @SuppressWarnings("unchecked")
        Map<String, Object> params = (Map<String, Object>) entries.get(0).get("params");
        assertThat(params.get("reason")).isEqualTo(PaymentsSectionWriter.REASON_NO_PLANNED_OR_PAID);
        assertThat(paymentsWriter(resolverOf(ImportProjectStatus.DRAFT)).total(plan)).isZero();
    }

    @Test
    void draftPaymentsWithNoRowsAreSkipped() {
        assertThat(parsePayments(ImportProjectStatus.DRAFT).draftSkipped()).isTrue();
    }

    @Test
    void activePaymentsAreNeverSkippedForMissingPlannedOrPaid() {
        PaymentsSectionWriter.Plan plan = parsePayments(ImportProjectStatus.ACTIVE, neither("Pusty", 5));
        assertThat(plan.draftSkipped()).isFalse();
        assertThat(plan.items()).hasSize(1);
        assertThat(ctx.report().build().lists()).doesNotContainKey(ReportCodes.PAYMENT_SKIPPED_DRAFT_PROJECT);
    }

    @Test
    void legacyJobWithNullStatusImportsPaymentsLikeActive() {
        put(ParseGroup.ROZLICZENIE, new RozliczenieData(null, List.of(neither("Pusty", 5))));
        PaymentsSectionWriter writer = paymentsWriter(storedResolver(null));
        PaymentsSectionWriter.Plan plan = writer.parse(ctx);
        assertThat(plan.draftSkipped()).isFalse();
        assertThat(plan.items()).hasSize(1);
    }

    @Test
    void skippedDraftPaymentsReportNoFailedCheckpoint() {
        PaymentsSectionWriter.Plan plan = parsePayments(ImportProjectStatus.DRAFT, neither("Pusty", 5));
        List<Checkpoint> checkpoints = paymentsWriter(resolverOf(ImportProjectStatus.DRAFT))
                .checkpoints(ctx, plan);
        assertThat(checkpoints).noneMatch(c -> "FAILED".equals(c.result()));
    }

    // ------------------------------------------------------------------ Requirement 15 and the draft guard

    private SectionActionGuard guard(ProjectStatus projectStatus, OfferStatus offerStatus) {
        OfferDao offerDao = mock(OfferDao.class);
        OfferEntity offer = new OfferEntity();
        offer.setStatus(offerStatus);
        when(offerDao.findByProjectIdOrderByIdAsc(PROJECT)).thenReturn(List.of(offer));
        ProjectEntity project = new ProjectEntity();
        project.setStatus(projectStatus);
        when(projectDao.findById(PROJECT)).thenReturn(Optional.of(project));
        return new SectionActionGuard(offerDao, projectDao, mock(GdriveImportSectionDao.class),
                mock(ImportedDataProbe.class));
    }

    @Test
    void draftProjectRefusesEveryActionButDeleteOnOfferAndAnnexes() {
        SectionActionGuard guard = guard(ProjectStatus.DRAFT, OfferStatus.DRAFT);
        for (GdriveImportSectionCode section : List.of(GdriveImportSectionCode.OFFER,
                GdriveImportSectionCode.ANNEXES)) {
            for (GdriveImportMode mode : List.of(GdriveImportMode.IMPORT_ONLY, GdriveImportMode.IMPORT_AND_ADD,
                    GdriveImportMode.IMPORT_AND_REPLACE)) {
                Verdict v = guard.checkDraftProject(PROJECT, mode, section);
                assertThat(v.refused()).as(section + "/" + mode).isTrue();
                assertThat(v.errorCode()).isEqualTo("error.gdriveImportAction.projectDraft");
            }
            Verdict delete = guard.checkDraftProject(PROJECT, GdriveImportMode.DELETE_IMPORTED, section);
            assertThat(delete.refused()).as(section + "/delete").isFalse();
        }
    }

    @Test
    void draftProjectDoesNotRefuseOtherSections() {
        SectionActionGuard guard = guard(ProjectStatus.DRAFT, OfferStatus.DRAFT);
        for (GdriveImportSectionCode section : GdriveImportSectionCode.values()) {
            if (section == GdriveImportSectionCode.OFFER || section == GdriveImportSectionCode.ANNEXES) {
                continue;
            }
            for (GdriveImportMode mode : GdriveImportMode.values()) {
                assertThat(guard.checkDraftProject(PROJECT, mode, section).refused())
                        .as(section + "/" + mode).isFalse();
            }
        }
    }

    @Test
    void activeProjectPassesTheDraftGuardForEveryMode() {
        SectionActionGuard guard = guard(ProjectStatus.ACTIVE, OfferStatus.APPROVED);
        for (GdriveImportMode mode : GdriveImportMode.values()) {
            for (GdriveImportSectionCode section : List.of(GdriveImportSectionCode.OFFER,
                    GdriveImportSectionCode.ANNEXES)) {
                assertThat(guard.checkDraftProject(PROJECT, mode, section).refused()).isFalse();
            }
        }
    }

    @Test
    void draftImportIsOutsideTheRequirement15Table() {
        // a draft project with a draft offer is not locked, so every mode passes the offer rule unchanged
        SectionActionGuard guard = guard(ProjectStatus.DRAFT, OfferStatus.DRAFT);
        for (GdriveImportMode mode : GdriveImportMode.values()) {
            for (GdriveImportSectionCode section : List.of(GdriveImportSectionCode.ESTIMATE,
                    GdriveImportSectionCode.OFFER)) {
                Verdict v = guard.checkOfferApproved(PROJECT, mode, section);
                assertThat(v.refused()).as(mode + "/" + section).isFalse();
                assertThat(v.effectiveMode()).isEqualTo(mode);
            }
        }
    }

    @Test
    void requirement15TableIsUnchangedForALockedProject() {
        SectionActionGuard guard = guard(ProjectStatus.ACTIVE, OfferStatus.APPROVED);
        Verdict offerReplace = guard.checkOfferApproved(PROJECT, GdriveImportMode.IMPORT_AND_REPLACE,
                GdriveImportSectionCode.OFFER);
        assertThat(offerReplace.errorCode()).isEqualTo(SectionActionRules.OFFER_APPROVED);
        assertThat(guard.checkOfferApproved(PROJECT, GdriveImportMode.DELETE_IMPORTED,
                GdriveImportSectionCode.ESTIMATE).refused()).isTrue();
        Verdict only = guard.checkOfferApproved(PROJECT, GdriveImportMode.IMPORT_ONLY,
                GdriveImportSectionCode.ESTIMATE);
        assertThat(only.refused()).isFalse();
        assertThat(only.effectiveMode()).isEqualTo(GdriveImportMode.IMPORT_AND_ADD);
    }
}
