package com.foremen.service.gdriveimport.writer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.foremen.controller.model.WorkReportRoomModel;
import com.foremen.dao.EstimateLineDao;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.ProjectMemberDao;
import com.foremen.dao.WorkItemDao;
import com.foremen.dao.WorkReportDao;
import com.foremen.dao.model.EstimateLineEntity;
import com.foremen.dao.model.EstimateLineRoomQtyEntity;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.ProjectMemberEntity;
import com.foremen.dao.model.WorkCategoryEntity;
import com.foremen.dao.model.WorkReportEntity;
import com.foremen.dao.model.WorkReportInputMode;
import com.foremen.service.WorkReportService;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel.HarmonogramPracData;
import com.foremen.service.gdriveimport.parse.ParseModel.OfertaLine;
import com.foremen.service.gdriveimport.parse.ParseModel.ScheduleCategory;
import com.foremen.service.gdriveimport.parse.ParseModel.Worker;
import com.foremen.service.gdriveimport.parse.ParseModel.WorkerLine;
import com.foremen.service.gdriveimport.parse.ParseModel.WorkersData;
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
import com.foremen.service.gdriveimport.writer.NaturalKeyIndexes.WorkReportKey;

/**
 * FOR-05-04b task 4.8 (Requirements 10.1 to 10.6, 21.1) - the {@code WORK_REPORTS} section. One unit per worker
 * sheet line with a positive quantity:
 *
 * <ul>
 *   <li>the line is matched to the estimate like the schedule writer does ({@link WorkerLineSupport}); a line that
 *       cannot be placed (no estimate line, no worker, category not covered) is skipped - the schedule section has
 *       already listed it as {@code workerLineUnmatched};</li>
 *   <li>a report for the worker, project and work is created through
 *       {@link WorkReportService#createImported}: always {@code SUBMITTED} (never approved, so no payroll),
 *       authored by the importing user, {@code clientUnitPrice} = the estimate line price, {@code payrollBasePrice}
 *       = the price of the worker's sheet;</li>
 *   <li>FOR-05-04c (Requirement 30): a report is created only for an {@code ACTIVE} import and a past stage
 *       ({@link ReportDecision}); the period is exactly the stage dates. A deferred stage, a stage without
 *       dates and a {@code DRAFT} import produce report entries, not units;</li>
 *   <li>the quantity is split over the rooms of the estimate line in proportion to its per-room quantities, the
 *       rounding remainder on the last room ({@link #split}).</li>
 * </ul>
 *
 * <p>After the last unit, a work whose {@code Progres} exceeds the reported sum is listed as
 * {@code progressWithoutWorker} (no report is created for it), and the totals per work are compared with
 * {@code Progres} (checkpoint {@code quantitiesVsProgress}).
 */
@Component
public class WorkReportsSectionWriter implements SectionWriter<WorkReportsSectionWriter.Plan> {

    public static final String SHEET = "Lista pracowników";
    public static final String SHEET_OFERTA = "Oferta";
    public static final String CHECKPOINT_REPORTS = "reportsCreated";
    public static final String CHECKPOINT_MATCHED = "linesMatchedToEstimate";
    public static final String CHECKPOINT_QUANTITIES = "quantitiesVsProgress";
    public static final String CHECKPOINT_NO_APPROVED = "noApprovedReports";
    public static final String ALREADY_PRESENT = "alreadyPresent";
    public static final String ENTITY_TYPE = "WORK_REPORT";

    /** Quantity tolerance of the comparison with {@code Progres}. */
    static final BigDecimal QTY_TOLERANCE = new BigDecimal("0.01");
    static final int QTY_SCALE = 3;

    /** A worker sheet line to report. */
    public record LineUnit(Worker worker, WorkerLine line, WorkerLineStageResolver.Placement placement,
                           ReportDecision decision) {
    }

    /** The progress of one work on {@code Oferta}: quantity and sheet row. */
    record Progress(BigDecimal qty, int row, String name) {
    }

    /** The parsed units and the running figures of the section. */
    public static final class Plan {
        final List<LineUnit> lines;
        final WorkerLineStageResolver.Context stages;
        final Map<Long, Progress> progressByWork;
        final Map<Long, BigDecimal> reportedByWork = new HashMap<>();
        /** FOR-05-04c (Requirement 30): the import is a {@code DRAFT}; no report is created. */
        boolean draft;
        /** The works with a placed line on a past stage; the only ones the progress checkpoints consider. */
        final java.util.Set<Long> pastWorks = new java.util.HashSet<>();
        int matched;
        int created;
        /** FOR-05-04c (17.3): the reports the project already holds; null = no check. */
        NaturalKeyIndex<WorkReportKey> existing;
        final AtomicInteger alreadyPresent = new AtomicInteger();

        Plan(List<LineUnit> lines, WorkerLineStageResolver.Context stages, Map<Long, Progress> progressByWork) {
            this.lines = lines;
            this.stages = stages;
            this.progressByWork = progressByWork;
        }

        public List<LineUnit> lines() {
            return lines;
        }
    }

    private final WorkReportService reportService;
    private final WorkReportDao reportDao;
    private final EstimateLineDao estimateLineDao;
    private final ProjectDao projectDao;
    private final ProjectMemberDao memberDao;
    private final WorkItemDao workItemDao;
    private final GdriveImportJobDao jobDao;
    private final EntityManager entityManager;
    private final ImportProjectStatusResolver statusResolver;
    private final TransactionTemplate tx;

    public WorkReportsSectionWriter(WorkReportService reportService, WorkReportDao reportDao,
                                    EstimateLineDao estimateLineDao, ProjectDao projectDao,
                                    ProjectMemberDao memberDao, WorkItemDao workItemDao,
                                    GdriveImportJobDao jobDao, EntityManager entityManager,
                                    ImportProjectStatusResolver statusResolver,
                                    PlatformTransactionManager transactionManager) {
        this.statusResolver = statusResolver;
        this.jobDao = jobDao;
        this.entityManager = entityManager;
        this.reportService = reportService;
        this.reportDao = reportDao;
        this.estimateLineDao = estimateLineDao;
        this.projectDao = projectDao;
        this.memberDao = memberDao;
        this.workItemDao = workItemDao;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Override
    public GdriveImportSectionCode code() {
        return GdriveImportSectionCode.WORK_REPORTS;
    }

    // ------------------------------------------------------------------ parse

    @Override
    public Plan parse(SectionContext context) {
        var result = context.parseOwn(ParseGroup.WORKERS);
        if (result == null || !result.ok() || result.data() == null) {
            throw new SectionFailedException("error.gdriveImport.parseFailed");
        }
        WorkersData workers = result.dataAs(WorkersData.class);
        List<OfertaLine> oferta = WorkerLineSupport.ofertaLines(context);
        WorkerLineStageResolver.Context stages = tx.execute(status ->
                WorkerLineStages.build(workItemDao.findAll(), oferta, WorkerLineStages.referenceStages(context)));
        WorkMatcher matcher = stages.matcher();

        Map<Long, Progress> progress = new LinkedHashMap<>();
        for (OfertaLine l : oferta) {
            if (l.progressQty() != null) {
                matcher.match(l.lp(), l.namePl(), l.nameRu()).ifPresent(m -> progress.merge(m.work().id(),
                        new Progress(l.progressQty(), l.row() == null ? 0 : l.row(), l.nameRu()),
                        (a, b) -> new Progress(a.qty().add(b.qty()), a.row(), a.name())));
            }
        }
        // Requirement 30: the status and the reference date come from the job.
        ImportProjectStatus status = context.jobId() == null ? ImportProjectStatus.ACTIVE
                : statusResolver.forJob(context.jobId());
        LocalDate reference = context.jobId() == null ? null : jobDao.findById(context.jobId())
                .map(GdriveImportJobEntity::getImportReferenceDate).orElse(null);
        if (reference == null) {
            reference = LocalDate.now();
        }
        WorkerLineStageResolver resolver = new WorkerLineStageResolver();
        List<LineUnit> lines = new ArrayList<>();
        Set<Long> pastWorks = new HashSet<>();
        int positiveLines = 0;
        for (Worker w : workers.workers()) {
            String sheet = w.sheet() == null ? w.name() : w.sheet();
            for (WorkerLine line : w.lines()) {
                if (line.qty() == null || line.qty().signum() <= 0 || line.nameRu() == null
                        || line.nameRu().isBlank()) {
                    continue;
                }
                positiveLines++;
                if (status == ImportProjectStatus.DRAFT) {
                    continue;
                }
                WorkerLineStageResolver.Placement placement = resolver.place(line, stages);
                int row = line.row() == null ? 0 : line.row();
                boolean noDates = WorkerLineStageResolver.REASON_NO_STAGE_DATES.equals(placement.unmatchedReason());
                if (!placement.placed() && !noDates) {
                    continue; // the schedule section lists it as workerLineUnmatched
                }
                ScheduleCategory stage = placement.stage();
                ReportDecision decision = ReportDecision.of(status, stage == null ? null : stage.start(),
                        stage == null ? null : stage.end(), reference);
                switch (decision.kind()) {
                    case CREATE -> {
                        lines.add(new LineUnit(w, line, placement, decision));
                        pastWorks.add(placement.workItemId());
                    }
                    case DEFER_NOT_PAST -> {
                        Map<String, Object> params = new LinkedHashMap<>();
                        params.put("worker", w.name());
                        params.put("name", line.nameRu());
                        params.put("from", String.valueOf(stage.start()));
                        params.put("to", String.valueOf(stage.end()));
                        context.report().entry(ReportCodes.WORK_REPORT_DEFERRED_STAGE, sheet, row, params);
                    }
                    case NO_STAGE_DATES -> {
                        Map<String, Object> params = new LinkedHashMap<>();
                        params.put("category", stage == null ? null : stage.name());
                        params.put("worker", w.name());
                        params.put("name", line.nameRu());
                        context.report().entry(ReportCodes.SCHEDULE_WITHOUT_DATES, sheet, row, params);
                    }
                    default -> {
                    }
                }
            }
        }
        if (status == ImportProjectStatus.DRAFT) {
            context.report().entry(ReportCodes.WORK_REPORTS_NOT_CREATED_DRAFT, SHEET, 1,
                    Map.of("count", positiveLines));
        }
        Plan plan = new Plan(lines, stages, progress);
        plan.draft = status == ImportProjectStatus.DRAFT;
        plan.pastWorks.addAll(pastWorks);
        plan.existing = tx.execute(txStatus -> NaturalKeyIndexes.WorkReports.load(reportDao, context.projectId()));
        return plan;
    }

    // ------------------------------------------------------------------ delete

    /** A tagged work report reduced to what the delete step needs. */
    record TaggedReport(Long id, Long importJobId, LocalDateTime updatedDate) {
    }

    /**
     * FOR-05-04c (Requirements 12.1, 13.2, 16.1): work reports tagged {@code WORK_REPORTS} are split by
     * {@link EditedAfterImportPartitioner}; unedited ones are deleted one per unit through
     * {@link WorkReportService#deleteById}, edited ones are kept and listed.
     */
    @Override
    public DeletePlan delete(SectionContext context) {
        List<TaggedReport> tagged = tx.execute(status -> reportDao.findAll((root, query, cb) -> cb.and(
                        cb.equal(root.get("project").get("id"), context.projectId()),
                        cb.isNotNull(root.get("importJobId")),
                        cb.equal(root.get("importSectionCode"), code().name())))
                .stream().map(r -> new TaggedReport(r.getId(), r.getImportJobId(), r.getUpdatedDate())).toList());
        Map<Long, LocalDateTime> finished = new HashMap<>();
        return planDelete(tagged, jobId -> finished.computeIfAbsent(jobId, id -> jobDao.findById(id)
                .map(GdriveImportJobEntity::getFinishedAt).orElse(null)),
                id -> tx.executeWithoutResult(status -> reportService.deleteById(id)));
    }

    static DeletePlan planDelete(List<TaggedReport> tagged, Function<Long, LocalDateTime> jobFinishedAt,
                                 Consumer<Long> deleter) {
        EditedAfterImportPartitioner.Partition<TaggedReport> parts = EditedAfterImportPartitioner.partition(
                tagged, TaggedReport::importJobId, TaggedReport::updatedDate, jobFinishedAt);
        List<Long> ids = parts.toDelete().stream().map(TaggedReport::id).toList();
        List<KeptRecord> kept = parts.kept().stream()
                .map(r -> KeptRecord.editedAfterImport(ENTITY_TYPE, r.id())).toList();
        return DeletePlan.of(ids.size(), kept, i -> {
            deleter.accept(ids.get(i));
            return UnitOutcome.SUCCEEDED;
        });
    }

    // ------------------------------------------------------------------ units

    @Override
    public int total(Plan parsed) {
        return parsed.lines.size();
    }

    /** What one line needs from the database. */
    private record Target(Long workerId, boolean covered, List<Long> roomIds, List<BigDecimal> roomQtys) {
    }

    @Override
    public UnitOutcome writeUnit(SectionContext context, Plan plan, int index) {
        LineUnit unit = plan.lines.get(index);
        WorkerLine line = unit.line();
        Long projectId = context.projectId();
        int row = line.row() == null ? 0 : line.row();
        String sheet = unit.worker().sheet() == null ? unit.worker().name() : unit.worker().sheet();

        // The work and the stage come from the shared resolver (FOR-05-04c Requirement 29.1). A line it cannot
        // place is listed as workerLineUnmatched by the schedule section and gets no report.
        // Only CREATE lines are units (parse applied ReportDecision), so the placement is complete.
        WorkerLineStageResolver.Placement placement = unit.placement();
        Long workItemId = placement.workItemId();

        Target target = tx.execute(status -> {
            EstimateLineEntity estimate = estimateLineDao.findByProjectIdWithWorkItemCategoryAndUnit(projectId)
                    .stream().filter(l -> l.getWorkItem() != null && workItemId.equals(l.getWorkItem().getId()))
                    .findFirst().orElse(null);
            if (estimate == null) {
                return null;
            }
            List<EstimateLineRoomQtyEntity> cells = new ArrayList<>();
            if (estimate.getRoomQtys() != null) {
                for (EstimateLineRoomQtyEntity c : estimate.getRoomQtys()) {
                    if (c.getRoom() != null && c.getQuantity() != null && c.getQuantity().signum() > 0) {
                        cells.add(c);
                    }
                }
            }
            cells.sort((a, b) -> a.getRoom().getId().compareTo(b.getRoom().getId()));
            WorkCategoryEntity category = estimate.getWorkItem().getWorkCategory();

            List<ProjectMemberEntity> members = memberDao.findByProjectIdWithUserAndRole(projectId);
            WorkerResolver.Resolution who = WorkerResolver.resolve(unit.worker().name(), members.stream()
                    .filter(m -> m.getUser() != null)
                    .map(m -> new WorkerResolver.Candidate(m.getUser().getId(), m.getUser().getName())).toList());
            Long workerId = who.userId();
            boolean covered = false;
            if (workerId != null && category != null) {
                for (ProjectMemberEntity m : members) {
                    if (m.getUser() != null && workerId.equals(m.getUser().getId()) && m.getWorkCategories() != null
                            && m.getWorkCategories().stream().anyMatch(c -> category.getId().equals(c.getId()))) {
                        covered = true;
                        break;
                    }
                }
            }
            return new Target(workerId, covered, cells.stream().map(c -> c.getRoom().getId()).toList(),
                    cells.stream().map(EstimateLineRoomQtyEntity::getQuantity).toList());
        });
        if (target == null || target.roomIds().isEmpty() || target.workerId() == null || !target.covered()) {
            return UnitOutcome.SKIPPED;
        }
        plan.matched++;

        // Requirement 30.3: the period is exactly the stage dates.
        LocalDate[] period = {unit.decision().from(), unit.decision().to()};

        List<BigDecimal> shares = split(line.qty(), target.roomQtys());
        List<WorkReportRoomModel> rows = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (int i = 0; i < shares.size(); i++) {
            if (shares.get(i).signum() > 0) {
                rows.add(new WorkReportRoomModel(null, target.roomIds().get(i), null, shares.get(i), null,
                        WorkReportInputMode.ABSOLUTE));
                total = total.add(shares.get(i));
            }
        }
        if (rows.isEmpty()) {
            return UnitOutcome.SKIPPED;
        }
        WorkReportKey key = new WorkReportKey(target.workerId(), workItemId, period[0], period[1]);
        if (plan.existing != null && plan.existing.exists(key)) {
            plan.alreadyPresent.incrementAndGet();
            reportAlreadyPresent(context, sheet, row, unit.worker().name(), line.nameRu(), period[0], period[1]);
            return UnitOutcome.SKIPPED;
        }
        final List<WorkReportRoomModel> roomRows = rows;
        tx.executeWithoutResult(status -> {
            Long id = reportService.createImported(projectId, workItemId, target.workerId(), period[0], period[1],
                    line.price(), null, roomRows).getId();
            WorkReportEntity entity = reportDao.findById(id).orElseThrow();
            tag(entity, context);
            // The provenance columns are insert-only (updatable = false) and the row is already inserted, so
            // the tag is written with one targeted update in the same transaction.
            entityManager.createNativeQuery("UPDATE work_reports SET import_job_id = :jobId, "
                    + "import_section_code = :code WHERE id = :id")
                    .setParameter("jobId", entity.getImportJobId())
                    .setParameter("code", entity.getImportSectionCode())
                    .setParameter("id", id).executeUpdate();
        });
        plan.created++;
        plan.reportedByWork.merge(workItemId, total, BigDecimal::add);
        return UnitOutcome.SUCCEEDED;
    }

    // ------------------------------------------------------------------ checkpoints

    @Override
    public List<Checkpoint> checkpoints(SectionContext context, Plan plan) {
        int lines = plan.lines.size();
        List<Checkpoint> out = new ArrayList<>();
        out.add(new Checkpoint(CHECKPOINT_REPORTS, plan.created >= lines ? "PASSED" : "WARNED", plan.created, lines,
                Map.of()));
        out.add(new Checkpoint(CHECKPOINT_MATCHED, plan.matched >= lines ? "PASSED" : "WARNED", plan.matched,
                lines, Map.of()));

        int compared = 0;
        int within = 0;
        for (Map.Entry<Long, Progress> e : plan.progressByWork.entrySet()) {
            if (!plan.pastWorks.contains(e.getKey())) {
                continue; // Requirement 30.6: only past-stage works are compared with Progres
            }
            BigDecimal progress = e.getValue().qty();
            BigDecimal reported = plan.reportedByWork.getOrDefault(e.getKey(), BigDecimal.ZERO);
            if (reported.signum() > 0) {
                compared++;
                if (reported.subtract(progress).compareTo(QTY_TOLERANCE) <= 0) {
                    within++;
                }
            }
            BigDecimal missing = progress.subtract(reported);
            if (missing.compareTo(QTY_TOLERANCE) > 0) {
                Map<String, Object> params = new LinkedHashMap<>();
                params.put("name", e.getValue().name());
                params.put("progress", progress);
                params.put("reported", reported);
                params.put("difference", missing);
                context.report().entry(ReportCodes.PROGRESS_WITHOUT_WORKER, SHEET_OFERTA, e.getValue().row(),
                        params);
            }
        }
        // A work reported beyond the progress, or reported while Oferta has no progress for it, is a mismatch.
        for (Map.Entry<Long, BigDecimal> e : plan.reportedByWork.entrySet()) {
            if (!plan.progressByWork.containsKey(e.getKey()) && !plan.progressByWork.isEmpty()) {
                compared++;
            }
        }
        boolean applicable = !plan.draft && !plan.pastWorks.isEmpty();
        out.add(new Checkpoint(CHECKPOINT_QUANTITIES,
                !applicable ? "NOT_APPLICABLE" : within >= compared ? "PASSED" : "WARNED", within, compared,
                Map.of()));

        int approved = tx.execute(status -> reportDao.findApprovedByProjectWithWorkItemAndWorker(context.projectId())
                .size());
        out.add(new Checkpoint(CHECKPOINT_NO_APPROVED, approved == 0 ? "PASSED" : "FAILED", approved, approved,
                Map.of()));
        return out;
    }

    // ------------------------------------------------------------------ pure helpers

    /**
     * Splits {@code qty} over the rooms in proportion to {@code weights}; every room but the last gets its
     * share rounded down to {@value #QTY_SCALE} decimals and the last room takes the remainder, so the shares
     * always add up to {@code qty} (at {@value #QTY_SCALE} decimals). Weights that add up to zero give the whole
     * quantity to the last room.
     */
    public static List<BigDecimal> split(BigDecimal qty, List<BigDecimal> weights) {
        BigDecimal quantity = qty.setScale(QTY_SCALE, RoundingMode.HALF_UP);
        int n = weights.size();
        List<BigDecimal> shares = new ArrayList<>();
        if (n == 0) {
            return shares;
        }
        BigDecimal sum = weights.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal allocated = BigDecimal.ZERO;
        for (int i = 0; i < n - 1; i++) {
            BigDecimal share = sum.signum() <= 0 ? BigDecimal.ZERO
                    : quantity.multiply(weights.get(i)).divide(sum, QTY_SCALE, RoundingMode.DOWN);
            shares.add(share);
            allocated = allocated.add(share);
        }
        shares.add(quantity.subtract(allocated));
        return shares;
    }

    /** FOR-05-04c (Requirement 17.4): the {@code alreadyPresent} entry of a report skipped by its natural key. */
    static void reportAlreadyPresent(SectionContext context, String sheet, int row, String worker, String name,
                                     LocalDate from, LocalDate to) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("worker", worker);
        params.put("name", name);
        params.put("from", from.toString());
        params.put("to", to.toString());
        context.report().entry(ReportCodes.ALREADY_PRESENT, sheet, row, params);
    }
}
