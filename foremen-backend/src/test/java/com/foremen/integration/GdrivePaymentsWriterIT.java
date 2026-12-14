package com.foremen.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.PaymentScheduleDao;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.GdriveImportStatus;
import com.foremen.dao.model.PaymentScheduleEntity;
import com.foremen.dao.model.PaymentTrancheEntity;
import com.foremen.dao.model.PaymentTransactionEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.gdriveimport.GdriveImportErrors;
import com.foremen.service.gdriveimport.GdriveImportLockGuard;
import com.foremen.service.gdriveimport.ImportContext;
import com.foremen.service.gdriveimport.report.ImportReport;
import com.foremen.service.gdriveimport.report.ImportReportBuilder;
import com.foremen.service.gdriveimport.report.ReportCodes;
import com.foremen.service.gdriveimport.script.ScriptRunner;
import com.foremen.service.gdriveimport.section.ParseCache;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionProgress;
import com.foremen.service.gdriveimport.section.SectionWriter;
import com.foremen.service.gdriveimport.section.UnitOutcome;
import com.foremen.service.gdriveimport.writer.PaymentsSectionWriter;
import com.foremen.service.payment.ManualSchedulerService;
import com.foremen.service.payment.PaymentScheduleService;
import com.foremen.service.payment.ReconciliationService;
import com.foremen.service.payment.ScheduleStatus;
import com.foremen.service.payment.TrancheStatus;
import com.foremen.service.payment.TransactionStatus;
import com.foremen.service.payment.dto.AddTrancheInput;
import com.foremen.service.payment.dto.ManualPayInput;

/**
 * FOR-05-04b task 4.10 - the PAYMENTS section writer against the real schema on both workbooks with the real
 * parser script: {@code lok254} pays by a percent plan (Plan column), {@code noakowskiego} by an invoice list
 * with euro and furniture rows that are skipped.
 *
 * <p>Repeatability: generator strategy - every test creates its own project and job; nothing is shared.
 *
 * <p>Validates: Requirements 12.1, 12.2, 12.3, 12.4, 12.5, 3.3
 */
class GdrivePaymentsWriterIT extends RoomsAutoimportItBase {

    private static final Path FIXTURES = Path.of("src/test/python/gdrive_import/fixtures");

    @Autowired private ScriptRunner scriptRunner;
    @Autowired private GdriveImportJobDao jobDao;
    @Autowired private GdriveImportLockGuard lockGuard;
    @Autowired private PaymentsSectionWriter writer;
    @Autowired private PaymentScheduleDao scheduleDao;
    @Autowired private PaymentScheduleService scheduleService;
    @Autowired private ManualSchedulerService manualScheduler;
    @Autowired private ReconciliationService reconciliation;

    private record Run(long projectId, long jobId, ImportReportBuilder report, SectionContext ctx) {
    }

    private record TrancheView(int seq, BigDecimal amount, BigDecimal paid, LocalDate due, String note,
                               TrancheStatus status) {
    }

    private record Txn(BigDecimal amount, LocalDate date, TransactionStatus status, int allocations,
                       Integer trancheSeq, BigDecimal allocated) {
    }

    private record Schedule(Long id, BigDecimal basis, ScheduleStatus status, List<TrancheView> tranches,
                            List<Txn> transactions) {
    }

    @BeforeEach
    void admin() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                String.valueOf(user("ADMIN").getId()), null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private Run start(String fixture) {
        Path workbook = FIXTURES.resolve(fixture);
        assumeTrue(Files.exists(workbook), "fixture " + fixture + " is missing (run tools/make_fixtures.py)");
        long projectId = createProject("gdrive-4.10");
        long jobId = tx().execute(s -> {
            GdriveImportJobEntity job = new GdriveImportJobEntity();
            job.setProjectId(projectId);
            job.setCreatedById(user("ADMIN").getId());
            job.setFileId("file-" + runId + "-" + projectId);
            job.setFileName(fixture);
            job.setStatus(GdriveImportStatus.RUNNING);
            return jobDao.save(job).getId();
        });
        ImportReportBuilder report = new ImportReportBuilder();
        ParseCache cache = new ParseCache(group -> scriptRunner.run(group, workbook));
        SectionContext ctx = new SectionContext(jobId, projectId, user("ADMIN").getId(), workbook, cache,
                new SectionProgress(s -> { }, 20), report, () -> false);
        return new Run(projectId, jobId, report, ctx);
    }

    private List<UnitOutcome> runSection(Run run, List<SectionWriter.Checkpoint> cps) {
        List<UnitOutcome> outcomes = new ArrayList<>();
        try (GdriveImportLockGuard.Scope ignored = lockGuard.bypass(new ImportContext(run.jobId(), run.projectId()))) {
            PaymentsSectionWriter.Plan plan = writer.parse(run.ctx());
            for (int i = 0; i < writer.total(plan); i++) {
                outcomes.add(writer.writeUnit(run.ctx(), plan, i));
            }
            cps.addAll(writer.checkpoints(run.ctx(), plan));
        }
        return outcomes;
    }

    private Schedule schedule(long projectId) {
        return tx().execute(s -> {
            PaymentScheduleEntity schedule = scheduleDao.findByProjectId(projectId).orElseThrow();
            List<TrancheView> tranches = new ArrayList<>();
            for (PaymentTrancheEntity t : schedule.getTranches()) {
                tranches.add(new TrancheView(t.getSeqNo(), t.getAmountGross(), t.getPaidGross(), t.getDueDate(),
                        t.getPayment().getNote(), t.getStatus()));
            }
            tranches.sort(Comparator.comparingInt(TrancheView::seq));
            List<PaymentTransactionEntity> txns = entityManager.createQuery(
                    "select x from PaymentTransactionEntity x where x.schedule.id = :id order by x.id",
                    PaymentTransactionEntity.class).setParameter("id", schedule.getId()).getResultList();
            List<Txn> transactions = new ArrayList<>();
            for (PaymentTransactionEntity x : txns) {
                var allocation = x.getAllocations().isEmpty() ? null : x.getAllocations().get(0);
                transactions.add(new Txn(x.getAmountGross(), x.getReceivedAt().atZoneSameInstant(java.time.ZoneOffset.UTC).toLocalDate(), x.getStatus(),
                        x.getAllocations().size(), allocation == null ? null : allocation.getTranche().getSeqNo(),
                        allocation == null ? null : allocation.getAmount()));
            }
            return new Schedule(schedule.getId(), schedule.getBasisGross(), schedule.getStatus(), tranches,
                    transactions);
        });
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> params(Map<String, Object> entry) {
        return (Map<String, Object>) entry.get("params");
    }

    private static Map<String, SectionWriter.Checkpoint> byCode(List<SectionWriter.Checkpoint> cps) {
        Map<String, SectionWriter.Checkpoint> m = new java.util.HashMap<>();
        cps.forEach(c -> m.put(c.code(), c));
        return m;
    }

    @Test
    void percentPlanWorkbookCreatesTranchesWithPercentAndSettlesPaidRowsOnTheirOwnTranche() {
        Run run = start("lok254.xlsx");
        List<SectionWriter.Checkpoint> cps = new ArrayList<>();
        List<UnitOutcome> outcomes = runSection(run, cps);

        Schedule schedule = schedule(run.projectId());
        List<TrancheView> tranches = schedule.tranches();
        assertThat(outcomes).hasSize(6).doesNotContain(UnitOutcome.SKIPPED);
        assertThat(tranches).hasSize(6);
        assertThat(tranches).extracting(TrancheView::seq).containsExactly(1, 2, 3, 4, 5, 6);
        assertThat(tranches.stream().map(TrancheView::amount).toList()).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("6652.80"), new BigDecimal("13305.60"), new BigDecimal("19958.40"),
                        new BigDecimal("23284.80"), new BigDecimal("3326.40"), new BigDecimal("27588.93"));

        // R12.4: the percent of the plan stays on the tranche; the invoice list row has none; basis = contract + changes
        assertThat(tranches.subList(0, 5)).extracting(TrancheView::note)
                .satisfiesExactly(n -> assertThat(n).startsWith("Plan: 10%"), n -> assertThat(n).startsWith("Plan: 20%"),
                        n -> assertThat(n).startsWith("Plan: 30%"), n -> assertThat(n).startsWith("Plan: 35%"),
                        n -> assertThat(n).startsWith("Plan: 5%"));
        assertThat(tranches.get(5).note()).doesNotContain("Plan:").contains("ZAL2026/10/11");
        assertThat(schedule.basis()).isEqualByComparingTo("68682.61");

        // R12.2: dates fall back to the nearest earlier dated row, else the project start (three warnings)
        assertThat(tranches.get(3).due()).isEqualTo(LocalDate.of(2026, 12, 8));
        assertThat(tranches.get(4).due()).isEqualTo(LocalDate.of(2026, 12, 8));
        assertThat(tranches.get(5).due()).isEqualTo(LocalDate.of(2026, 12, 8));
        assertThat(tranches.get(0).due()).isEqualTo(tranches.get(2).due());
        assertThat(outcomes.stream().filter(o -> o == UnitOutcome.WARNED)).hasSize(3);
        ImportReport report = run.report().build();
        assertThat(report.lists().get(ReportCodes.PAYMENT_WITHOUT_DATE)).hasSize(3);
        assertThat(report.lists().get(ReportCodes.PAYMENT_ROW_SKIPPED)).isNull();

        // R12.2: five paid rows, each settled on its own tranche for its own amount, none on the unpaid row
        assertThat(schedule.transactions()).hasSize(5)
                .allSatisfy(t -> {
                    assertThat(t.status()).isEqualTo(TransactionStatus.CONFIRMED);
                    assertThat(t.allocations()).isEqualTo(1);
                    assertThat(t.allocated()).isEqualByComparingTo(t.amount());
                });
        assertThat(schedule.transactions()).extracting(Txn::trancheSeq).containsExactly(1, 2, 3, 4, 6);
        assertThat(schedule.transactions().get(3).date()).isEqualTo(LocalDate.of(2026, 12, 8));
        assertThat(tranches.get(4).paid()).isEqualByComparingTo("0");
        assertThat(tranches).filteredOn(t -> t.status() == TrancheStatus.PAID).hasSize(5);
        assertThat(tranches.get(4).status()).isNotEqualTo(TrancheStatus.PAID);
        assertThat(schedule.status()).isEqualTo(ScheduleStatus.PUBLISHED);

        // R12.5: paid total equals Rozliczone; the invoiced total is above Wartości, which fails the check
        Map<String, SectionWriter.Checkpoint> cp = byCode(cps);
        assertThat(cp.get("tranchesCreated").passed()).isEqualTo(6);
        assertThat(cp.get("tranchesCreated").total()).isEqualTo(6);
        assertThat(cp.get("paidMarked").passed()).isEqualTo(5);
        assertThat(cp.get("rowsUnderstood").result()).isEqualTo("PASSED");
        SectionWriter.Checkpoint totals = cp.get("totalsMatchSummary");
        assertThat(totals.result()).isEqualTo("FAILED");
        assertThat((BigDecimal) totals.params().get("paidActual")).isEqualByComparingTo("90790.53");
        assertThat((BigDecimal) totals.params().get("paidExpected")).isEqualByComparingTo("90790.53");
        assertThat((BigDecimal) totals.params().get("tranchesActual")).isEqualByComparingTo("94116.93");
        assertThat((BigDecimal) totals.params().get("tranchesExpected")).isEqualByComparingTo("68682.61");
        assertThat((BigDecimal) totals.params().get("expected")).isEqualByComparingTo("68682.61");
        assertThat((BigDecimal) totals.params().get("actual")).isEqualByComparingTo("94116.93");
    }

    @Test
    void invoiceListWorkbookSkipsEuroAndFurnitureRowsWithReasons() {
        Run run = start("noakowskiego.xlsx");
        List<SectionWriter.Checkpoint> cps = new ArrayList<>();
        List<UnitOutcome> outcomes = runSection(run, cps);

        Schedule schedule = schedule(run.projectId());
        List<TrancheView> tranches = schedule.tranches();
        assertThat(outcomes).hasSize(20);
        assertThat(outcomes.stream().filter(o -> o == UnitOutcome.SKIPPED)).hasSize(12);
        assertThat(tranches).hasSize(8);
        assertThat(tranches.stream().map(TrancheView::amount).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo("188096.26");
        // no plan percent in the invoice list
        assertThat(tranches).extracting(TrancheView::note).allSatisfy(n -> assertThat(n).doesNotContain("Plan:"));
        assertThat(schedule.basis()).isEqualByComparingTo("152076.61");

        // dates: own date, else the nearest earlier dated imported row (the euro row after it is not used)
        assertThat(tranches.get(0).due()).isEqualTo(LocalDate.of(2026, 9, 17));
        assertThat(tranches.get(6).due()).isEqualTo(LocalDate.of(2026, 12, 10));
        assertThat(tranches.get(7).due()).isEqualTo(LocalDate.of(2026, 12, 10));
        assertThat(outcomes.stream().filter(o -> o == UnitOutcome.WARNED)).isEmpty();

        // paid rows: seven transactions, the eighth tranche is open
        assertThat(schedule.transactions()).hasSize(7);
        assertThat(schedule.transactions().stream().map(Txn::amount).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo("176236.52");
        assertThat(schedule.transactions().get(0).date()).isEqualTo(LocalDate.of(2026, 9, 17));
        assertThat(tranches.get(7).status()).isNotEqualTo(TrancheStatus.PAID);
        assertThat(schedule.status()).isEqualTo(ScheduleStatus.PUBLISHED);

        // R12.3: euro and furniture rows are skipped with their sheet row and a reason
        ImportReport report = run.report().build();
        var skipped = report.lists().get(ReportCodes.PAYMENT_ROW_SKIPPED);
        assertThat(skipped).hasSize(12);
        assertThat(skipped.stream().filter(e -> "euro".equals(params(e).get("reason")))).hasSize(3);
        assertThat(skipped.stream().filter(e -> "nonProject".equals(params(e).get("reason")))).hasSize(9);
        assertThat(skipped).extracting(e -> e.get("row")).contains(14, 15, 16, 18, 19, 29)
                .doesNotContain(7, 13, 17);
        assertThat(skipped).allSatisfy(e -> assertThat(e.get("sheet")).isEqualTo("Rozliczenie"));

        Map<String, SectionWriter.Checkpoint> cp = byCode(cps);
        assertThat(cp.get("tranchesCreated").passed()).isEqualTo(8);
        assertThat(cp.get("paidMarked").passed()).isEqualTo(7);
        assertThat(cp.get("paidMarked").total()).isEqualTo(7);
        assertThat(cp.get("rowsUnderstood").passed()).isEqualTo(20);
        assertThat(cp.get("totalsMatchSummary").result()).isEqualTo("FAILED");
        assertThat((BigDecimal) cp.get("totalsMatchSummary").params().get("paidActual"))
                .isEqualByComparingTo("176236.52");
    }

    @Test
    void importedScheduleIsLockedForManualWritesAndImportEntryPointsRefuseOutsideTheImportScope() {
        Run run = start("noakowskiego.xlsx");
        runSection(run, new ArrayList<>());
        Schedule schedule = schedule(run.projectId());
        Long scheduleId = schedule.id();

        // manual writes of the schedule services are refused while the job runs
        assertThatThrownBy(() -> manualScheduler.addTrancheAnytime(scheduleId,
                new AddTrancheInput(new BigDecimal("10"), LocalDate.now())))
                .isInstanceOfSatisfying(ForemenApiException.class,
                        e -> assertThat(e.getMessageCode()).isEqualTo(GdriveImportErrors.LOCKED));
        assertThatThrownBy(() -> scheduleService.publish(scheduleId))
                .isInstanceOfSatisfying(ForemenApiException.class,
                        e -> assertThat(e.getMessageCode()).isEqualTo(GdriveImportErrors.LOCKED));
        // a tranche of this schedule (a fixed id would hit another test's unlocked project in a shared run)
        Long trancheId = tx().execute(s -> scheduleDao.findById(scheduleId).orElseThrow()
                .getTranches().get(0).getId());
        assertThatThrownBy(() -> reconciliation.markTranchePaid(trancheId, new ManualPayInput(null, null)))
                .isInstanceOfSatisfying(ForemenApiException.class,
                        e -> assertThat(e.getMessageCode()).isEqualTo(GdriveImportErrors.LOCKED));

        // the import-only entry points do not run outside the import scope of the project
        assertThatThrownBy(() -> scheduleService.createForImport(run.projectId(), BigDecimal.TEN))
                .isInstanceOf(ForemenApiException.class);
        assertThatThrownBy(() -> manualScheduler.addTrancheForImport(scheduleId, BigDecimal.TEN, LocalDate.now(),
                null)).isInstanceOf(ForemenApiException.class);
        assertThatThrownBy(() -> reconciliation.settleTrancheForImport(scheduleId, 1L, null))
                .isInstanceOf(ForemenApiException.class);
        assertThatThrownBy(() -> scheduleService.publishForImport(scheduleId))
                .isInstanceOf(ForemenApiException.class);
    }
}
