package com.foremen.service.gdriveimport.writer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.GdriveImportSectionDao;
import com.foremen.dao.PaymentScheduleDao;
import com.foremen.dao.PaymentTrancheDao;
import com.foremen.dao.PaymentTransactionDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.GdriveImportMode;
import com.foremen.dao.model.PaymentScheduleEntity;
import com.foremen.dao.model.PaymentTrancheEntity;
import com.foremen.dao.model.PaymentTransactionEntity;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel.Payment;
import com.foremen.service.gdriveimport.parse.ParseModel.RozliczenieData;
import com.foremen.service.gdriveimport.parse.ParseModel.RozliczenieSummary;
import com.foremen.service.gdriveimport.report.ReportCodes;
import com.foremen.service.gdriveimport.section.DeletePlan;
import com.foremen.service.gdriveimport.section.DeletePlan.KeptRecord;
import com.foremen.service.gdriveimport.section.EditedAfterImportPartitioner;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionFailedException;
import com.foremen.service.gdriveimport.section.SectionWriter;
import com.foremen.service.gdriveimport.section.UnitOutcome;
import com.foremen.service.gdriveimport.status.ImportProjectStatus;
import com.foremen.service.gdriveimport.status.ImportProjectStatusResolver;
import com.foremen.service.payment.ManualSchedulerService;
import com.foremen.service.payment.PaymentScheduleService;
import com.foremen.service.payment.ReconciliationService;
import com.foremen.service.payment.dto.ManualPayInput;

/**
 * FOR-05-04b task 4.10 (Requirement 12) - the {@code PAYMENTS} section: the client payment rows of
 * {@code Rozliczenie} become the project's payment schedule.
 *
 * <ul>
 *   <li>One tranche per payment row with a gross amount (R12.1). The tranche amount is the {@code Suma} of the
 *       row; the percent of the plan ({@code Plan}), the invoice label, the comment and the free text of the row
 *       go to the tranche note (R12.4). The schedule basis is the contract plus the changes of the summary
 *       ({@code Wartości}), else its total, else the sum of the tranches.</li>
 *   <li>A row flagged paid ({@code Zapłacone}) is settled at once through the reconciliation service: one
 *       manual payment transaction for the tranche amount, allocated to that tranche only, dated by
 *       {@code Data wystawienia}; when the row has no date, the date of the nearest earlier dated row; when
 *       there is none, the project start date with the warning {@code paymentWithoutDate} (R12.2). The same
 *       date is the due date of the tranche.</li>
 *   <li>A row that is not a project payment is skipped and reported as {@code paymentRowSkipped} with the sheet
 *       row and one reason (R12.3): {@code nonProject} (the rows from the "umowa netto" / furniture row on),
 *       {@code euro} (an amount in euro), {@code amountWithoutTotal} (split rows with amounts but no total),
 *       {@code noAmount} (text only, or a zero amount).</li>
 *   <li>The schedule is published and its status derived by the schedule service ({@code SETTLED} when every
 *       tranche is paid) after every row; no client notification is raised (design D5).</li>
 *   <li>Checkpoints (design B13): {@code tranchesCreated}, {@code paidMarked}, {@code rowsUnderstood} (the rows
 *       that were imported or deliberately skipped as euro or non-project, of all rows) and
 *       {@code totalsMatchSummary}: the tranche total against {@code Wartości} and the paid total against
 *       {@code Rozliczone}, within the money tolerance.</li>
 * </ul>
 *
 * <p>All writes go through {@link PaymentScheduleService}, {@link ManualSchedulerService} and
 * {@link ReconciliationService}, which accept the import's calls only inside its bypass scope. A row is one
 * unit and one transaction; the schedule is created by the first unit that needs it and published by the last
 * unit.
 */
@Component
public class PaymentsSectionWriter implements SectionWriter<PaymentsSectionWriter.Plan> {

    public static final String SHEET = "Rozliczenie";
    public static final String CHECKPOINT_TRANCHES = "tranchesCreated";
    public static final String CHECKPOINT_PAID = "paidMarked";
    public static final String CHECKPOINT_ROWS = "rowsUnderstood";
    public static final String CHECKPOINT_TOTALS = "totalsMatchSummary";

    public static final String REASON_NON_PROJECT = "nonProject";
    public static final String REASON_EURO = "euro";
    public static final String REASON_AMOUNT_WITHOUT_TOTAL = "amountWithoutTotal";
    public static final String REASON_NO_AMOUNT = "noAmount";
    /** Parameter {@code reason} of {@code paymentSkippedDraftProject} (Requirement 28.4). */
    public static final String REASON_NO_PLANNED_OR_PAID = "noPlannedOrPaid";

    private static final int MAX_NOTE = 1000;

    /** Report code of a row skipped because the tranche label already exists (Requirement 17.2). */
    public static final String ALREADY_PRESENT = "alreadyPresent";
    /** Entity type of a kept payment tranche in the delete report. */
    public static final String ENTITY_TYPE = "PAYMENT_TRANCHE";

    /**
     * One sheet row.
     *
     * @param row            the parsed row
     * @param skipReason     why the row is not imported, or {@code null} when it becomes a tranche
     * @param amount         the gross amount of the tranche (set when not skipped)
     * @param date           the issue date, the date of the nearest earlier dated row, or the project start
     * @param dateFromProject the date is the project start (the row has no date and no earlier dated row)
     * @param paid           the row is flagged paid
     * @param note           the tranche note
     */
    public record Item(Payment row, String skipReason, BigDecimal amount, LocalDate date, boolean dateFromProject,
                       boolean paid, String note) {
        boolean skipped() {
            return skipReason != null;
        }
    }

    /** Counters and sums of what was written, filled as the units commit. */
    public static final class Stats {
        final AtomicInteger tranches = new AtomicInteger();
        final AtomicInteger paid = new AtomicInteger();
        final AtomicInteger alreadyPresent = new AtomicInteger();
        final AtomicInteger alreadyPresentPaid = new AtomicInteger();
        private BigDecimal tranchesTotal = BigDecimal.ZERO;
        private BigDecimal paidTotal = BigDecimal.ZERO;

        synchronized void tranche(BigDecimal amount) {
            tranchesTotal = tranchesTotal.add(amount);
        }

        synchronized void paid(BigDecimal amount) {
            paidTotal = paidTotal.add(amount);
        }

        synchronized BigDecimal tranchesTotal() {
            return tranchesTotal;
        }

        synchronized BigDecimal paidTotal() {
            return paidTotal;
        }
    }

    /**
     * @param items      all rows in sheet order
     * @param summary    the summary block of the sheet (may be {@code null})
     * @param basis      the schedule basis
     * @param scheduleId the id of the schedule, set once the first unit that writes a tranche has committed
     * @param stats      counters of what was written
     * @param existing   FOR-05-04c (Requirement 17.3): the tranches the project already holds, by label;
     *                   {@code null} unless the section's mode is {@code IMPORT_AND_ADD}
     * @param draftSkipped FOR-05-04c (Requirement 28.4): a {@code DRAFT} import whose source has neither a
     *                   planned nor a paid payment; the section has zero units
     */
    public record Plan(List<Item> items, RozliczenieSummary summary, BigDecimal basis,
                       AtomicReference<Long> scheduleId, Stats stats, NaturalKeyIndex<Payment> existing,
                       boolean draftSkipped) {

        public Plan(List<Item> items, RozliczenieSummary summary, BigDecimal basis,
                    AtomicReference<Long> scheduleId, Stats stats, NaturalKeyIndex<Payment> existing) {
            this(items, summary, basis, scheduleId, stats, existing, false);
        }

        public Plan(List<Item> items, RozliczenieSummary summary, BigDecimal basis,
                    AtomicReference<Long> scheduleId, Stats stats) {
            this(items, summary, basis, scheduleId, stats, null);
        }
    }

    private final PaymentScheduleService scheduleService;
    private final ManualSchedulerService manualScheduler;
    private final ReconciliationService reconciliation;
    private final ProjectDao projectDao;
    private final GdriveImportProperties properties;
    private final PaymentScheduleDao scheduleDao;
    private final PaymentTrancheDao trancheDao;
    private final PaymentTransactionDao transactionDao;
    private final GdriveImportJobDao jobDao;
    private final GdriveImportSectionDao sectionDao;
    private final EntityManager entityManager;
    private final ImportProjectStatusResolver statusResolver;
    private final TransactionTemplate tx;

    public PaymentsSectionWriter(PaymentScheduleService scheduleService, ManualSchedulerService manualScheduler,
                                 ReconciliationService reconciliation, ProjectDao projectDao,
                                 GdriveImportProperties properties, PaymentScheduleDao scheduleDao,
                                 PaymentTrancheDao trancheDao, PaymentTransactionDao transactionDao,
                                 GdriveImportJobDao jobDao, GdriveImportSectionDao sectionDao,
                                 EntityManager entityManager, ImportProjectStatusResolver statusResolver,
                                 PlatformTransactionManager transactionManager) {
        this.statusResolver = statusResolver;
        this.scheduleDao = scheduleDao;
        this.trancheDao = trancheDao;
        this.transactionDao = transactionDao;
        this.jobDao = jobDao;
        this.sectionDao = sectionDao;
        this.entityManager = entityManager;
        this.scheduleService = scheduleService;
        this.manualScheduler = manualScheduler;
        this.reconciliation = reconciliation;
        this.projectDao = projectDao;
        this.properties = properties;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Override
    public GdriveImportSectionCode code() {
        return GdriveImportSectionCode.PAYMENTS;
    }

    // ------------------------------------------------------------------ parse

    @Override
    public Plan parse(SectionContext context) {
        var result = context.parseOwn(ParseGroup.ROZLICZENIE);
        if (result == null || !result.ok() || result.data() == null) {
            throw new SectionFailedException("error.gdriveImport.parseFailed");
        }
        RozliczenieData data = result.dataAs(RozliczenieData.class);
        if (context.jobId() != null && statusResolver.forJob(context.jobId()) == ImportProjectStatus.DRAFT
                && !hasPlannedOrPaid(data.payments())) {
            // Requirement 28.4: a draft with nothing planned or paid imports no payment section
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("reason", REASON_NO_PLANNED_OR_PAID);
            context.report().entry(ReportCodes.PAYMENT_SKIPPED_DRAFT_PROJECT, SHEET, 0, params);
            return new Plan(List.of(), data.summary(), BigDecimal.ZERO.setScale(2), new AtomicReference<>(),
                    new Stats(), null, true);
        }
        LocalDate projectStart = tx.execute(s -> projectDao.findById(context.projectId())
                .map(p -> p.getStartDate()).orElse(null));
        if (projectStart == null) {
            projectStart = LocalDate.now();
        }

        List<Item> items = new ArrayList<>();
        LocalDate lastDate = null;
        BigDecimal rowsTotal = BigDecimal.ZERO;
        for (Payment p : data.payments()) {
            int rowNo = p.row() == null ? 0 : p.row();
            String reason = skipReason(p);
            if (reason != null) {
                Map<String, Object> params = new LinkedHashMap<>();
                params.put("reason", reason);
                if (p.label() != null) {
                    params.put("label", p.label());
                }
                BigDecimal shown = amountOf(p);
                if (shown != null) {
                    params.put("amount", shown);
                }
                context.report().entry(ReportCodes.PAYMENT_ROW_SKIPPED, SHEET, rowNo, params);
                items.add(new Item(p, reason, null, null, false, false, null));
                continue;
            }
            LocalDate date = p.issueDate();
            boolean fromProject = false;
            if (date == null) {
                date = lastDate;
            }
            if (date == null) {
                date = projectStart;
                fromProject = true;
                Map<String, Object> params = new LinkedHashMap<>();
                if (p.label() != null) {
                    params.put("label", p.label());
                }
                params.put("amount", amountOf(p));
                context.report().entry(ReportCodes.PAYMENT_WITHOUT_DATE, SHEET, rowNo, params);
            } else if (p.issueDate() != null) {
                lastDate = p.issueDate();
            }
            BigDecimal amount = amountOf(p).setScale(2, RoundingMode.HALF_UP);
            rowsTotal = rowsTotal.add(amount);
            items.add(new Item(p, null, amount, date, fromProject, isPaid(p.paid()), note(p)));
        }
        NaturalKeyIndex<Payment> existing = null;
        if (effectiveMode(context) == GdriveImportMode.IMPORT_AND_ADD) {
            existing = tx.execute(status ->
                    NaturalKeyIndexes.Payments.load(scheduleDao, trancheDao, context.projectId()));
        }
        return new Plan(List.copyOf(items), data.summary(), basis(data.summary(), rowsTotal),
                new AtomicReference<>(), new Stats(), existing, false);
    }

    /** The section's effective mode: its mode_override, else the job's mode, else the initial import. */
    private GdriveImportMode effectiveMode(SectionContext context) {
        if (context.jobId() == null) {
            return GdriveImportMode.INITIAL_IMPORT;
        }
        GdriveImportMode jobMode = jobDao.findById(context.jobId()).map(j -> j.effectiveMode())
                .orElse(GdriveImportMode.INITIAL_IMPORT);
        return sectionDao.findByJobIdAndCode(context.jobId(), code().name())
                .map(s -> s.effectiveMode(jobMode)).orElse(jobMode);
    }

    // ------------------------------------------------------------------ delete

    /**
     * FOR-05-04c (Requirements 12.1, 13.2, 16.1): tranches tagged PAYMENTS are split by
     * {@link EditedAfterImportPartitioner}. A tranche counts as edited when either the tranche row or its
     * unified client_payments row changed after the job finished. Each unedited tranche is removed from its
     * schedule (the owned collection cascades to the client_payments row) together with the settlement
     * transaction the import recorded for it; the statuses are then re-derived through
     * {@link PaymentScheduleService#publishForImport}. The schedule itself is not tagged and stays.
     */
    @Override
    public DeletePlan delete(SectionContext context) {
        Map<Long, LocalDateTime> finished = new HashMap<>();
        EditedAfterImportPartitioner.Partition<PaymentTrancheEntity> parts = tx.execute(status -> {
            List<PaymentTrancheEntity> tagged = scheduleDao.findByProjectId(context.projectId())
                    .map(s -> trancheDao.findByScheduleIdOrderBySeqNoAsc(s.getId()).stream()
                            .filter(t -> code().name().equals(t.getImportSectionCode()))
                            .toList())
                    .orElse(List.of());
            return EditedAfterImportPartitioner.partition(tagged, PaymentTrancheEntity::getImportJobId,
                    PaymentsSectionWriter::lastUpdated,
                    jobId -> finished.computeIfAbsent(jobId, id -> jobDao.findById(id)
                            .map(GdriveImportJobEntity::getFinishedAt).orElse(null)));
        });
        List<Long> ids = parts.toDelete().stream().map(PaymentTrancheEntity::getId).toList();
        List<KeptRecord> kept = parts.kept().stream()
                .map(t -> KeptRecord.editedAfterImport(ENTITY_TYPE, t.getId())).toList();
        return DeletePlan.of(ids.size(), kept, i -> {
            tx.executeWithoutResult(status -> deleteTranche(ids.get(i)));
            return UnitOutcome.SUCCEEDED;
        });
    }

    private static LocalDateTime lastUpdated(PaymentTrancheEntity t) {
        LocalDateTime own = t.getUpdatedDate();
        LocalDateTime base = t.getPayment() == null ? null : t.getPayment().getUpdatedDate();
        if (own == null) {
            return base;
        }
        return base != null && base.isAfter(own) ? base : own;
    }

    private void deleteTranche(Long trancheId) {
        PaymentTrancheEntity tranche = trancheDao.findById(trancheId).orElse(null);
        if (tranche == null) {
            return;
        }
        PaymentScheduleEntity schedule = tranche.getSchedule();
        // the settlement transaction of this tranche: drop its allocations, then a transaction left empty
        for (PaymentTransactionEntity txn : transactionDao.findByScheduleIdOrderByIdAsc(schedule.getId())) {
            boolean touched = txn.getAllocations().removeIf(a -> a.getTranche() != null
                    && trancheId.equals(a.getTranche().getId()));
            if (touched && txn.getAllocations().isEmpty()) {
                transactionDao.delete(txn);
            }
        }
        entityManager.flush();
        schedule.getTranches().remove(tranche);
        scheduleDao.save(schedule);
        entityManager.flush();
        if (!schedule.getTranches().isEmpty()) {
            scheduleService.publishForImport(schedule.getId());
        }
    }

    @Override
    public int total(Plan parsed) {
        return parsed.items().size();
    }

    // ------------------------------------------------------------------ write

    @Override
    public UnitOutcome writeUnit(SectionContext context, Plan plan, int index) {
        Item item = plan.items().get(index);
        if (item.skipped()) {
            return UnitOutcome.SKIPPED;
        }
        if (plan.existing() != null && plan.existing().exists(item.row())) {
            plan.stats().alreadyPresent.incrementAndGet();
            if (item.paid()) {
                plan.stats().alreadyPresentPaid.incrementAndGet();
            }
            if (ReportCodes.isKnown(ALREADY_PRESENT)) {
                Map<String, Object> params = new LinkedHashMap<>();
                if (item.row().label() != null) {
                    params.put("label", item.row().label());
                }
                params.put("amount", item.amount());
                context.report().entry(ALREADY_PRESENT, SHEET, item.row().row() == null ? 0 : item.row().row(),
                        params);
            }
            return UnitOutcome.SKIPPED;
        }
        Long projectId = context.projectId();
        Long[] created = {null};
        tx.executeWithoutResult(status -> {
            Long scheduleId = plan.scheduleId().get();
            if (scheduleId == null) {
                // a schedule left by an earlier import or by hand is extended, never created twice
                scheduleId = scheduleDao.findByProjectId(projectId).map(PaymentScheduleEntity::getId)
                        .orElseGet(() -> scheduleService.createForImport(projectId, plan.basis()));
                created[0] = scheduleId;
            }
            Long trancheId = manualScheduler.addTrancheForImport(scheduleId, item.amount(), item.date(), item.note());
            tagTranche(context, trancheId);
            if (item.paid()) {
                // UTC midnight: the date stays the same day for readers east of UTC (Poland) and in UTC
                OffsetDateTime at = item.date().atStartOfDay().atOffset(ZoneOffset.UTC);
                reconciliation.settleTrancheForImport(scheduleId, trancheId,
                        new ManualPayInput(cut(item.row().label(), 200), at));
            }
            // publishes (idempotent) and derives the statuses after every row, so a later failed unit
            // never leaves the imported schedule a draft or wrongly settled
            scheduleService.publishForImport(scheduleId);
        });
        if (created[0] != null) {
            plan.scheduleId().set(created[0]);
        }
        plan.stats().tranches.incrementAndGet();
        plan.stats().tranche(item.amount());
        if (item.paid()) {
            plan.stats().paid.incrementAndGet();
            plan.stats().paid(item.amount());
        }
        return item.dateFromProject() ? UnitOutcome.WARNED : UnitOutcome.SUCCEEDED;
    }

    /**
     * Tags the new tranche and its unified payment row. The tag columns are insert-only and the schedule
     * service has already inserted the rows, so the tag is written with a targeted update (which leaves
     * updated_date alone).
     */
    private void tagTranche(SectionContext context, Long trancheId) {
        if (context.jobId() == null) {
            return;
        }
        PaymentTrancheEntity tranche = trancheDao.findById(trancheId).orElseThrow();
        tag(tranche, context);
        tag(tranche.getPayment(), context);
        entityManager.createNativeQuery(
                "UPDATE payment_tranches SET import_job_id = :jobId, import_section_code = :code WHERE id = :id")
                .setParameter("jobId", tranche.getImportJobId())
                .setParameter("code", tranche.getImportSectionCode())
                .setParameter("id", trancheId).executeUpdate();
        entityManager.createNativeQuery(
                "UPDATE client_payments SET import_job_id = :jobId, import_section_code = :code "
                        + "WHERE id = (SELECT client_payment_id FROM payment_tranches WHERE id = :id)")
                .setParameter("jobId", tranche.getPayment().getImportJobId())
                .setParameter("code", tranche.getPayment().getImportSectionCode())
                .setParameter("id", trancheId).executeUpdate();
    }

    // ------------------------------------------------------------------ checkpoints

    @Override
    public List<Checkpoint> checkpoints(SectionContext context, Plan plan) {
        if (plan.draftSkipped()) {
            // nothing was meant to be imported: the sheet totals are not compared with an empty schedule
            return List.of(
                    new Checkpoint(CHECKPOINT_TRANCHES, "PASSED", 0, 0, Map.of()),
                    new Checkpoint(CHECKPOINT_PAID, "PASSED", 0, 0, Map.of()),
                    new Checkpoint(CHECKPOINT_ROWS, "PASSED", 0, 0, Map.of()),
                    new Checkpoint(CHECKPOINT_TOTALS, "SKIPPED", 0, 0, Map.of()));
        }
        int allRows = plan.items().size();
        int importable = (int) plan.items().stream().filter(i -> !i.skipped()).count()
                - plan.stats().alreadyPresent.get();
        int paidRows = (int) plan.items().stream().filter(i -> !i.skipped() && i.paid()).count()
                - plan.stats().alreadyPresentPaid.get();
        int understood = (int) plan.items().stream().filter(i -> !i.skipped()
                || REASON_EURO.equals(i.skipReason()) || REASON_NON_PROJECT.equals(i.skipReason())).count();
        List<Checkpoint> out = new ArrayList<>();
        out.add(ratio(CHECKPOINT_TRANCHES, plan.stats().tranches.get(), importable));
        out.add(ratio(CHECKPOINT_PAID, plan.stats().paid.get(), paidRows));
        out.add(ratio(CHECKPOINT_ROWS, understood, allRows));
        out.add(totals(plan));
        return out;
    }

    private static Checkpoint ratio(String code, int passed, int total) {
        String result = passed >= total ? "PASSED" : passed * 10 >= total * 9 ? "WARNED" : "FAILED";
        return new Checkpoint(code, result, passed, total, Map.of());
    }

    /** Tranche total against {@code Wartości}, paid total against {@code Rozliczone} (R12.5). */
    private Checkpoint totals(Plan plan) {
        RozliczenieSummary s = plan.summary();
        if (plan.stats().alreadyPresent.get() > 0) {
            // the sheet totals include rows skipped as present: a comparison would be misleading
            return new Checkpoint(CHECKPOINT_TOTALS, "SKIPPED", 0, 0, Map.of());
        }
        BigDecimal tranchesExpected = s == null ? null : s.total();
        BigDecimal paidExpected = s == null ? null : s.settled();
        if (tranchesExpected == null && paidExpected == null) {
            return new Checkpoint(CHECKPOINT_TOTALS, "SKIPPED", 0, 0, Map.of());
        }
        BigDecimal tranchesActual = plan.stats().tranchesTotal();
        BigDecimal paidActual = plan.stats().paidTotal();
        boolean tranchesOk = tranchesExpected == null || within(tranchesExpected, tranchesActual);
        boolean paidOk = paidExpected == null || within(paidExpected, paidActual);

        Map<String, Object> params = new LinkedHashMap<>();
        // the money check shows the first pair that differs, else the tranche pair
        boolean showPaid = tranchesOk && !paidOk || tranchesExpected == null;
        params.put("expected", scale(showPaid ? paidExpected : tranchesExpected));
        params.put("actual", scale(showPaid ? paidActual : tranchesActual));
        if (tranchesExpected != null) {
            params.put("tranchesExpected", scale(tranchesExpected));
            params.put("tranchesActual", scale(tranchesActual));
        }
        if (paidExpected != null) {
            params.put("paidExpected", scale(paidExpected));
            params.put("paidActual", scale(paidActual));
        }
        int passed = (tranchesOk ? 1 : 0) + (paidOk ? 1 : 0);
        int total = (tranchesExpected == null ? 0 : 1) + (paidExpected == null ? 0 : 1);
        return new Checkpoint(CHECKPOINT_TOTALS, tranchesOk && paidOk ? "PASSED" : "FAILED", passed, total, params);
    }

    private boolean within(BigDecimal expected, BigDecimal actual) {
        return actual.subtract(expected).abs().compareTo(properties.toleranceMoney()) <= 0;
    }

    // ------------------------------------------------------------------ helpers

    /**
     * Requirement 28.4: the source has a planned payment (a total above zero or a plan percentage above zero)
     * or a payment marked as paid (a set flag or an amount above zero). A row that is never imported (not a
     * project payment, or in euro) does not count.
     */
    static boolean hasPlannedOrPaid(List<Payment> payments) {
        if (payments == null) {
            return false;
        }
        for (Payment p : payments) {
            if (Boolean.TRUE.equals(p.nonProject()) || "EUR".equalsIgnoreCase(p.currency())) {
                continue;
            }
            boolean planned = p.amounts() != null && p.amounts().total() != null
                    && p.amounts().total().signum() > 0
                    || p.planPct() != null && p.planPct().signum() > 0;
            if (planned || isPaidMarked(p.paid())) {
                return true;
            }
        }
        return false;
    }

    /** A paid value that is a set flag or an amount above zero. */
    static boolean isPaidMarked(Object paid) {
        if (isPaid(paid)) {
            return true;
        }
        if (paid instanceof Number n) {
            return new BigDecimal(n.toString()).signum() > 0;
        }
        if (paid instanceof String s) {
            try {
                return new BigDecimal(s.trim().replace(',', '.').replace(" ", "")).signum() > 0;
            } catch (NumberFormatException e) {
                return false;
            }
        }
        return false;
    }

    /** Why a row is not a project payment, or {@code null} when it is. */
    static String skipReason(Payment p) {
        if (Boolean.TRUE.equals(p.nonProject())) {
            return REASON_NON_PROJECT;
        }
        if ("EUR".equalsIgnoreCase(p.currency())) {
            return REASON_EURO;
        }
        if ("AMOUNT_WITHOUT_TOTAL".equals(p.kind())) {
            return REASON_AMOUNT_WITHOUT_TOTAL;
        }
        BigDecimal amount = amountOf(p);
        if (amount == null || amount.signum() <= 0) {
            return REASON_NO_AMOUNT;
        }
        return null;
    }

    /** The gross amount of the row: its {@code Suma}, else the sum of its amount cells. */
    static BigDecimal amountOf(Payment p) {
        if (p.amounts() == null) {
            return null;
        }
        if (p.amounts().total() != null) {
            return p.amounts().total();
        }
        BigDecimal sum = null;
        for (BigDecimal part : new BigDecimal[] {p.amounts().contract(), p.amounts().changes(),
                p.amounts().build(), p.amounts().finish()}) {
            if (part != null) {
                sum = sum == null ? part : sum.add(part);
            }
        }
        return sum;
    }

    /** The paid flag is a checkbox (TRUE) in the sheet. */
    static boolean isPaid(Object paid) {
        if (paid instanceof Boolean b) {
            return b;
        }
        if (paid instanceof String s) {
            String t = s.trim().toLowerCase(Locale.ROOT);
            return t.equals("true") || t.equals("tak") || t.equals("так") || t.equals("yes");
        }
        return false;
    }

    /** Contract plus changes of the summary, else its total, else the sum of the tranches (R12.4). */
    static BigDecimal basis(RozliczenieSummary s, BigDecimal rowsTotal) {
        if (s != null && (s.contract() != null || s.changes() != null)) {
            BigDecimal sum = (s.contract() == null ? BigDecimal.ZERO : s.contract())
                    .add(s.changes() == null ? BigDecimal.ZERO : s.changes());
            return sum.setScale(2, RoundingMode.HALF_UP);
        }
        if (s != null && s.total() != null) {
            return s.total().setScale(2, RoundingMode.HALF_UP);
        }
        return rowsTotal.setScale(2, RoundingMode.HALF_UP);
    }

    /** {@code Plan: 10%} when the row has a percent, then the label, the comment and the free text. */
    static String note(Payment p) {
        List<String> parts = new ArrayList<>();
        if (p.planPct() != null) {
            parts.add("Plan: " + p.planPct().setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
                    + "%");
        }
        add(parts, p.label());
        add(parts, p.comment());
        if (p.notes() != null) {
            p.notes().forEach(n -> add(parts, n));
        }
        return parts.isEmpty() ? null : cut(String.join(" | ", parts), MAX_NOTE);
    }

    private static void add(List<String> parts, String value) {
        if (value != null && !value.isBlank()) {
            parts.add(value.trim());
        }
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    private static BigDecimal scale(BigDecimal v) {
        return v == null ? null : v.setScale(2, RoundingMode.HALF_UP);
    }
}
