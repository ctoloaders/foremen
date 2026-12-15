package com.foremen.service.gdriveimport.writer;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.foremen.controller.model.schedule.AssignRoomsRequest;
import com.foremen.controller.model.schedule.BarEntry;
import com.foremen.controller.model.schedule.PlanActualWorker;
import com.foremen.controller.model.schedule.SaveBarsRequest;
import com.foremen.dao.EstimateLineDao;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.GdriveImportSectionDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.ProjectScheduleAssignmentDao;
import com.foremen.dao.ProjectScheduleBarDao;
import com.foremen.dao.ProjectScheduleDao;
import com.foremen.dao.WorkCategoryDao;
import com.foremen.dao.WorkItemDao;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.GdriveImportMode;
import com.foremen.dao.model.ProjectScheduleAssignmentEntity;
import com.foremen.dao.model.ProjectScheduleBarEntity;
import com.foremen.dao.model.ProjectScheduleEntity;
import com.foremen.dao.model.WorkCategoryEntity;
import com.foremen.service.ProjectScheduleService;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel.GanttDay;
import com.foremen.service.gdriveimport.parse.ParseModel.HarmonogramPracData;
import com.foremen.service.gdriveimport.parse.ParseModel.ScheduleCategory;
import com.foremen.service.gdriveimport.parse.ParseModel.Worker;
import com.foremen.service.gdriveimport.parse.ParseModel.WorkerLine;
import com.foremen.service.gdriveimport.parse.ParseModel.WorkersData;
import com.foremen.service.gdriveimport.report.ReportCodes;
import com.foremen.service.gdriveimport.section.DeletePlan;
import com.foremen.service.gdriveimport.section.DeletePlan.KeptRecord;
import com.foremen.service.gdriveimport.section.EditedAfterImportPartitioner;
import com.foremen.service.gdriveimport.section.ImportTagged;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionFailedException;
import com.foremen.service.gdriveimport.section.SectionWriter;
import com.foremen.service.gdriveimport.section.UnitOutcome;
import com.foremen.service.schedule.RoomWork;
import com.foremen.service.schedule.ScheduleAssignmentService;

/**
 * FOR-05-04b task 4.7 (Requirements 9.1 to 9.4, 21.1) - the {@code SCHEDULE} section. Units, in order:
 *
 * <ol>
 *   <li><b>One unit per category bar.</b> A category of {@code Harmonogram prac} with days or a value gets a
 *       bar from its {@code Start}/{@code End} on the half-day grid ({@link #halfDays}); a category with zero
 *       days and zero value gets none. The bar is saved through {@link ProjectScheduleService#saveBars} for
 *       every project member whose work categories include the category (the assignment of the members to the
 *       bar, Requirement 9.2); a category nobody covers gets the virtual uncovered bar. A category without
 *       dates is listed as {@code scheduleWithoutDates}; a category that is not a row of the estimate (no
 *       estimated work in it) or has no catalog category is skipped.</li>
 *   <li><b>One unit per worker sheet line</b> (the works distribution, Requirement 9.3). The line's Russian name
 *       is matched to the estimate: the {@code Oferta} row with the same Russian name first (its code, Polish
 *       name), then the catalog name. The worker (the project member of the sheet's name) gets the rooms of
 *       that work through {@link ScheduleAssignmentService#assign}, so the quantity of the line is split over
 *       the rooms of the estimate line (FOR-05-10c). A line that cannot be placed is listed as
 *       {@code workerLineUnmatched} with the worker, the name and the sum.</li>
 * </ol>
 *
 * <p>The Gantt grid of the sheet is used only to cross-check the dates: a category whose grid does not agree with
 * {@code Start}/{@code End} is listed as {@code ganttDateMismatch}. An absent grid (the usual case: the cells are
 * only coloured) is not an error.
 */
@Component
public class ScheduleSectionWriter implements SectionWriter<ScheduleSectionWriter.Plan> {

    public static final String SHEET = "Harmonogram prac";
    public static final String CHECKPOINT_BARS = "barsCreated";
    public static final String CHECKPOINT_ASSIGNMENTS = "assignmentsCreated";
    public static final String CHECKPOINT_GANTT = "ganttDatesAgree";
    /** FOR-05-04c (Requirement 29.6). */
    public static final String CHECKPOINT_MATCH_CONFIDENCE = "workerLinesMatchConfidence";
    public static final String SHEET_WORKERS = "Lista pracowników";
    public static final String REASON_NOT_IN_ESTIMATE = "notInEstimate";
    public static final String REASON_NO_WORKER = "noWorker";
    public static final String REASON_NOT_COVERED = "categoryNotCovered";
    public static final String REASON_NO_SCHEDULE = "noSchedule";
    public static final String REASON_ASSIGN_REFUSED = "assignRefused";
    /** FOR-05-04c (Requirement 17.3): a bar or assignment skipped because it already exists. */
    public static final String ALREADY_PRESENT = "alreadyPresent";
    /** Entity types of a kept record in the delete report. */
    public static final String ENTITY_BAR = "SCHEDULE_BAR";
    public static final String ENTITY_ASSIGNMENT = "SCHEDULE_ASSIGNMENT";

    /** A category bar to write; the half-days are {@code null} when the category has no usable dates. */
    public record BarUnit(ScheduleCategory category, Long workCategoryId, Integer startHalfDays,
                          Integer durationHalfDays) {
    }

    /** A worker sheet line to distribute. */
    public record LineUnit(Worker worker, WorkerLine line) {
    }

    /** The quantity placed on one work, with the first sheet row and name for the report. */
    static final class Placed {
        BigDecimal qty = BigDecimal.ZERO;
        final int row;
        final String name;

        Placed(int row, String name) {
            this.row = row;
            this.name = name;
        }
    }

    /** The parsed units and the running figures of the section. */
    public static final class Plan {
        final List<BarUnit> bars;
        final List<LineUnit> lines;
        /** FOR-05-04c (Requirement 29): the shared work and stage resolution of a worker line. */
        final WorkerLineStageResolver resolver = new WorkerLineStageResolver();
        final WorkerLineStageResolver.Context stages;
        final Map<String, Long> claimed = new HashMap<>();
        /** Lines placed with each confidence and lines that ended unmatched (Requirement 29.6). */
        int highLines;
        int mediumLines;
        int unmatchedLines;
        /** Quantity placed per catalogue work over all workers, for {@code workerLineOverAssigned} (29.8). */
        final Map<Long, Placed> placedByWork = new LinkedHashMap<>();
        /** FOR-05-04c: index of the existing bars; {@code null} unless the mode adds to existing data. */
        NaturalKeyIndex<NaturalKeyIndexes.ScheduleItem> existing;
        int barsPresent;
        int assignmentsPresent;
        int gridCategories;
        int gridAgree;
        int barsCreated;
        int assignmentsExpected;
        int distributed;

        Plan(List<BarUnit> bars, List<LineUnit> lines, WorkerLineStageResolver.Context stages) {
            this.bars = bars;
            this.lines = lines;
            this.stages = stages;
        }

        public List<BarUnit> bars() {
            return bars;
        }

        public List<LineUnit> lines() {
            return lines;
        }
    }

    private final ProjectScheduleService scheduleService;
    private final ScheduleAssignmentService assignmentService;
    private final ProjectScheduleDao scheduleDao;
    private final ProjectScheduleBarDao barDao;
    private final EstimateLineDao estimateLineDao;
    private final ProjectDao projectDao;
    private final WorkCategoryDao workCategoryDao;
    private final WorkItemDao workItemDao;
    private final ProjectScheduleAssignmentDao assignmentDao;
    private final GdriveImportJobDao jobDao;
    private final GdriveImportSectionDao sectionDao;
    private final EntityManager entityManager;
    private final TransactionTemplate tx;

    public ScheduleSectionWriter(ProjectScheduleService scheduleService, ScheduleAssignmentService assignmentService,
                                 ProjectScheduleDao scheduleDao, ProjectScheduleBarDao barDao,
                                 EstimateLineDao estimateLineDao, ProjectDao projectDao,
                                 WorkCategoryDao workCategoryDao, WorkItemDao workItemDao,
                                 ProjectScheduleAssignmentDao assignmentDao, GdriveImportJobDao jobDao,
                                 GdriveImportSectionDao sectionDao, EntityManager entityManager,
                                 PlatformTransactionManager transactionManager) {
        this.assignmentDao = assignmentDao;
        this.jobDao = jobDao;
        this.sectionDao = sectionDao;
        this.entityManager = entityManager;
        this.scheduleService = scheduleService;
        this.assignmentService = assignmentService;
        this.scheduleDao = scheduleDao;
        this.barDao = barDao;
        this.estimateLineDao = estimateLineDao;
        this.projectDao = projectDao;
        this.workCategoryDao = workCategoryDao;
        this.workItemDao = workItemDao;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Override
    public GdriveImportSectionCode code() {
        return GdriveImportSectionCode.SCHEDULE;
    }

    // ------------------------------------------------------------------ parse

    @Override
    public Plan parse(SectionContext context) {
        var result = context.parseOwn(ParseGroup.HARMONOGRAM_PRAC);
        if (result == null || !result.ok() || result.data() == null) {
            throw new SectionFailedException("error.gdriveImport.parseFailed");
        }
        HarmonogramPracData data = result.dataAs(HarmonogramPracData.class);

        LocalDate projectStart = tx.execute(status -> projectDao.findById(context.projectId())
                .map(p -> p.getStartDate()).orElse(null));
        LocalDate anchor = projectStart != null ? projectStart : data.start();
        if (anchor == null) {
            anchor = data.categories().stream().map(ScheduleCategory::start).filter(d -> d != null)
                    .min(LocalDate::compareTo).orElse(null);
        }
        List<WorkCategoryEntity> catalog = tx.execute(status -> {
            List<WorkCategoryEntity> all = new ArrayList<>();
            workCategoryDao.findAll().forEach(c -> {
                if (c.isActive()) {
                    all.add(c);
                }
            });
            return all;
        });

        Plan plan = new Plan(new ArrayList<>(), new ArrayList<>(),
                tx.execute(status -> WorkerLineStages.load(context, workItemDao.findAll())));
        Map<Integer, List<GanttDay>> grid = new HashMap<>();
        for (GanttDay g : data.ganttDays()) {
            if (g.categoryNo() != null) {
                grid.computeIfAbsent(g.categoryNo(), k -> new ArrayList<>()).add(g);
            }
        }
        for (ScheduleCategory category : data.categories()) {
            if (!hasWork(category)) {
                continue; // zero days and zero value: no bar (Requirement 9.1)
            }
            Integer start = null;
            Integer duration = null;
            if (anchor != null && category.start() != null && category.end() != null) {
                int[] h = halfDays(anchor, category.start(), category.end());
                start = h[0];
                duration = h[1];
            }
            plan.bars.add(new BarUnit(category, categoryId(catalog, category), start, duration));
            checkGantt(context, plan, category, grid.get(category.no()));
        }
        WorkersData workers = WorkerLineSupport.referenceWorkers(context);
        for (Worker w : workers.workers()) {
            for (WorkerLine line : w.lines()) {
                plan.lines.add(new LineUnit(w, line));
            }
        }
        if (effectiveMode(context) == GdriveImportMode.IMPORT_AND_ADD) {
            plan.existing = tx.execute(status -> NaturalKeyIndexes.Schedule.load(scheduleDao, barDao,
                    context.projectId()));
        }
        return plan;
    }

    /** The Gantt grid, when present, must agree with {@code Start}/{@code End}; a mismatch is a warning. */
    private static void checkGantt(SectionContext context, Plan plan, ScheduleCategory category,
                                   List<GanttDay> runs) {
        if (runs == null || runs.isEmpty() || category.start() == null || category.end() == null) {
            return;
        }
        plan.gridCategories++;
        LocalDate from = runs.stream().map(GanttDay::from).filter(d -> d != null).min(LocalDate::compareTo)
                .orElse(null);
        LocalDate to = runs.stream().map(GanttDay::to).filter(d -> d != null).max(LocalDate::compareTo).orElse(null);
        if (ganttAgrees(category.start(), category.end(), from, to)) {
            plan.gridAgree++;
            return;
        }
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("category", category.name());
        params.put("start", category.start().toString());
        params.put("end", category.end().toString());
        params.put("ganttFrom", from == null ? null : from.toString());
        params.put("ganttTo", to == null ? null : to.toString());
        context.report().entry(ReportCodes.GANTT_DATE_MISMATCH, SHEET, category.row() == null ? 0 : category.row(),
                params);
    }

    // ------------------------------------------------------------------ units

    @Override
    public int total(Plan parsed) {
        return parsed.bars.size() + parsed.lines.size();
    }

    @Override
    public UnitOutcome writeUnit(SectionContext context, Plan plan, int index) {
        if (index < plan.bars.size()) {
            return writeBar(context, plan, plan.bars.get(index));
        }
        return distribute(context, plan, plan.lines.get(index - plan.bars.size()));
    }

    private UnitOutcome writeBar(SectionContext context, Plan plan, BarUnit unit) {
        ScheduleCategory category = unit.category();
        int row = category.row() == null ? 0 : category.row();
        if (unit.startHalfDays() == null) {
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("category", category.name());
            params.put("days", category.days());
            context.report().entry(ReportCodes.SCHEDULE_WITHOUT_DATES, SHEET, row, params);
            return UnitOutcome.SKIPPED;
        }
        if (unit.workCategoryId() == null) {
            return UnitOutcome.SKIPPED;
        }
        if (plan.existing != null && plan.existing.exists(new NaturalKeyIndexes.BarItem(unit.workCategoryId()))) {
            plan.barsPresent++;
            reportAlreadyPresent(context, row, Map.of("category", String.valueOf(category.name()),
                    "workCategoryId", unit.workCategoryId()));
            return UnitOutcome.SKIPPED;
        }
        Long projectId = context.projectId();
        record Prepared(boolean isRow, long version, List<PlanActualWorker> covering) {
        }
        Prepared prepared = tx.execute(status -> {
            boolean isRow = estimateLineDao.findByProjectIdWithWorkItemCategoryAndUnit(projectId).stream()
                    .anyMatch(l -> unit.workCategoryId().equals(l.getWorkItem().getWorkCategory().getId()));
            long version = scheduleDao.findByProjectId(projectId).map(ProjectScheduleEntity::getVersion)
                    .map(Long::longValue).orElse(0L);
            List<PlanActualWorker> covering = assignmentService.activeWorkers(projectId).stream()
                    .filter(w -> w.categoryIds().contains(unit.workCategoryId())).toList();
            return new Prepared(isRow, version, covering);
        });
        if (!prepared.isRow()) {
            return UnitOutcome.SKIPPED; // no estimated work in the category: it is not a row of the schedule
        }
        double startDay = unit.startHalfDays() / 2.0;
        double durationDays = unit.durationHalfDays() / 2.0;
        List<BarEntry> entries = new ArrayList<>();
        if (prepared.covering().isEmpty()) {
            entries.add(new BarEntry(null, unit.workCategoryId(), startDay, durationDays));
        } else {
            for (PlanActualWorker w : prepared.covering()) {
                entries.add(new BarEntry(w.projectMemberId(), unit.workCategoryId(), startDay, durationDays));
            }
        }
        tx.executeWithoutResult(status -> {
            Set<Long> before = barIds(projectId);
            scheduleService.saveBars(projectId, new SaveBarsRequest(prepared.version(), entries));
            tagNewBars(context, projectId, before);
        });
        plan.barsCreated++;
        plan.assignmentsExpected += prepared.covering().size();
        return UnitOutcome.SUCCEEDED;
    }

    private UnitOutcome distribute(SectionContext context, Plan plan, LineUnit unit) {
        WorkerLine line = unit.line();
        Long projectId = context.projectId();
        int row = line.row() == null ? 0 : line.row();
        String sheet = unit.worker().sheet() == null ? unit.worker().name() : unit.worker().sheet();

        WorkerLineStageResolver.Placement placement = plan.resolver.place(line, plan.stages);
        if (!placement.placed()) {
            return unmatched(context, plan, unit, sheet, row, placement.unmatchedReason());
        }
        reportPlacement(context, unit, sheet, row, placement);
        Long workItemId = placement.workItemId();

        record Target(Long memberId, Long categoryId, List<RoomWork> cells, boolean memberCovers) {
        }
        Target target = tx.execute(status -> {
            List<PlanActualWorker> members = assignmentService.activeWorkers(projectId);
            WorkerResolver.Resolution who = WorkerResolver.resolve(unit.worker().name(),
                    members.stream().map(m -> new WorkerResolver.Candidate(m.projectMemberId(), m.name())).toList());
            List<RoomWork> cells = ScheduleAssignmentService
                    .derive(estimateLineDao.findByProjectIdWithWorkItemCategoryAndUnit(projectId)).stream()
                    .filter(c -> workItemId.equals(c.workItemId()) && c.quantity().signum() > 0).toList();
            Long memberId = who.kind() == WorkerResolver.Kind.MATCHED ? who.userId() : null;
            Long categoryId = cells.isEmpty() ? null : cells.get(0).categoryId();
            boolean covers = memberId != null && categoryId != null && members.stream()
                    .anyMatch(m -> m.projectMemberId().equals(memberId) && m.categoryIds().contains(categoryId));
            return new Target(memberId, categoryId, cells, covers);
        });
        if (target.cells().isEmpty()) {
            return unmatched(context, plan, unit, sheet, row, REASON_NOT_IN_ESTIMATE);
        }
        if (target.memberId() == null) {
            return unmatched(context, plan, unit, sheet, row, REASON_NO_WORKER);
        }
        if (!target.memberCovers()) {
            return unmatched(context, plan, unit, sheet, row, REASON_NOT_COVERED);
        }
        if (plan.existing != null && plan.existing.exists(
                new NaturalKeyIndexes.AssignmentItem(target.categoryId(), target.memberId()))) {
            plan.assignmentsPresent++;
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("worker", unit.worker().name());
            params.put("name", line.nameRu());
            params.put("workCategoryId", target.categoryId());
            params.put("memberId", target.memberId());
            reportAlreadyPresent(context, row, params);
            countPlaced(plan, placement, line, row);
            return UnitOutcome.SKIPPED;
        }
        Optional<Long> version = tx.execute(status -> scheduleDao.findByProjectId(projectId)
                .map(ProjectScheduleEntity::getVersion));
        if (version.isEmpty()) {
            return unmatched(context, plan, unit, sheet, row, REASON_NO_SCHEDULE);
        }

        // A cell already given to another worker of this import stays with that worker (one owner per cell).
        List<AssignRoomsRequest.Cell> free = new ArrayList<>();
        boolean sharedWithOthers = false;
        for (RoomWork cell : target.cells()) {
            String key = cell.workItemId() + ":" + cell.roomId();
            Long owner = plan.claimed.get(key);
            if (owner == null) {
                free.add(new AssignRoomsRequest.Cell(cell.workItemId(), cell.roomId()));
            } else if (!owner.equals(target.memberId())) {
                sharedWithOthers = true;
            }
        }
        if (free.isEmpty()) {
            countPlaced(plan, placement, line, row);
            return sharedWithOthers ? UnitOutcome.WARNED : UnitOutcome.SUCCEEDED;
        }
        tx.executeWithoutResult(status -> {
            Set<Long> before = assignmentIds(projectId);
            assignmentService.assign(new AssignRoomsRequest(projectId, version.get(), target.memberId(), free,
                    true));
            tagNewAssignments(context, projectId, before);
        });
        for (AssignRoomsRequest.Cell c : free) {
            plan.claimed.put(c.workItemId() + ":" + c.roomId(), target.memberId());
        }
        plan.distributed++;
        countPlaced(plan, placement, line, row);
        return sharedWithOthers ? UnitOutcome.WARNED : UnitOutcome.SUCCEEDED;
    }

    /** Reports a fuzzy match and a stage conflict of a placed line (Requirements 29.2c, 29.3). */
    private static void reportPlacement(SectionContext context, LineUnit unit, String sheet, int row,
                                        WorkerLineStageResolver.Placement placement) {
        if (placement.fuzzy()) {
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("worker", unit.worker().name());
            params.put("name", unit.line().nameRu());
            params.put("matchedName", placement.matchedName());
            params.put("similarity", placement.similarity());
            context.report().entry(ReportCodes.WORKER_LINE_FUZZY_MATCHED, sheet, row, params);
        }
        if (placement.stageConflict()) {
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("worker", unit.worker().name());
            params.put("name", unit.line().nameRu());
            params.put("stage", placement.stageNo());
            context.report().entry(ReportCodes.WORKER_LINE_STAGE_CONFLICT, sheet, row, params);
        }
    }

    /** A line that ended placed: its confidence and its quantity count towards the checkpoint and the excess. */
    private static void countPlaced(Plan plan, WorkerLineStageResolver.Placement placement, WorkerLine line,
                                    int row) {
        if (placement.confidence() == WorkerLineStageResolver.Confidence.HIGH) {
            plan.highLines++;
        } else {
            plan.mediumLines++;
        }
        if (line.qty() != null && line.qty().signum() > 0) {
            Placed placed = plan.placedByWork.computeIfAbsent(placement.workItemId(),
                    k -> new Placed(row, line.nameRu()));
            placed.qty = placed.qty.add(line.qty());
        }
    }

    private static UnitOutcome unmatched(SectionContext context, Plan plan, LineUnit unit, String sheet, int row,
                                         String reason) {
        plan.unmatchedLines++;
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("worker", unit.worker().name());
        params.put("name", unit.line().nameRu());
        params.put("sum", unit.line().sum());
        params.put("reason", reason);
        context.report().entry(ReportCodes.WORKER_LINE_UNMATCHED, sheet, row, params);
        return UnitOutcome.SKIPPED;
    }

    // ------------------------------------------------------------------ checkpoints

    @Override
    public List<Checkpoint> checkpoints(SectionContext context, Plan plan) {
        int assignments = tx.execute(status -> scheduleDao.findByProjectId(context.projectId())
                .map(s -> (int) barDao.findByScheduleId(s.getId()).stream()
                        .filter(b -> b.getProjectMember() != null).count())
                .orElse(0));
        int bars = plan.bars.size() - plan.barsPresent;
        List<Checkpoint> out = new ArrayList<>();
        out.add(new Checkpoint(CHECKPOINT_BARS, plan.barsCreated >= bars ? "PASSED" : "WARNED", plan.barsCreated,
                bars, Map.of()));
        int created = Math.min(assignments, plan.assignmentsExpected);
        out.add(new Checkpoint(CHECKPOINT_ASSIGNMENTS, created >= plan.assignmentsExpected ? "PASSED" : "WARNED",
                created, plan.assignmentsExpected, Map.of("distributed", plan.distributed)));
        out.add(new Checkpoint(CHECKPOINT_GANTT, plan.gridAgree >= plan.gridCategories ? "PASSED" : "WARNED",
                plan.gridAgree, plan.gridCategories, Map.of()));
        int placedLines = plan.highLines + plan.mediumLines;
        Map<String, Object> confidence = new LinkedHashMap<>();
        confidence.put("high", plan.highLines);
        confidence.put("medium", plan.mediumLines);
        confidence.put("unmatched", plan.unmatchedLines);
        out.add(new Checkpoint(CHECKPOINT_MATCH_CONFIDENCE, plan.mediumLines == 0 ? "PASSED" : "WARNED",
                plan.highLines, placedLines, confidence));
        reportOverAssigned(context, plan);
        return out;
    }

    /**
     * Requirement 29.8: the quantities of the placed lines of one estimate line over all workers against the
     * estimate quantity; an excess above the tolerance is reported, nothing is clipped.
     */
    private void reportOverAssigned(SectionContext context, Plan plan) {
        if (plan.placedByWork.isEmpty()) {
            return;
        }
        Map<Long, BigDecimal> estimated = tx.execute(status -> {
            Map<Long, BigDecimal> sums = new HashMap<>();
            for (RoomWork c : ScheduleAssignmentService
                    .derive(estimateLineDao.findByProjectIdWithWorkItemCategoryAndUnit(context.projectId()))) {
                sums.merge(c.workItemId(), c.quantity(), BigDecimal::add);
            }
            return sums;
        });
        plan.placedByWork.forEach((workItemId, placed) -> {
            BigDecimal quantity = estimated.get(workItemId);
            if (quantity == null) {
                return;
            }
            BigDecimal excess = placed.qty.subtract(quantity);
            if (excess.compareTo(WorkReportsSectionWriter.QTY_TOLERANCE) > 0) {
                Map<String, Object> params = new LinkedHashMap<>();
                params.put("name", placed.name);
                params.put("assigned", placed.qty);
                params.put("estimated", quantity);
                params.put("difference", excess);
                context.report().entry(ReportCodes.WORKER_LINE_OVER_ASSIGNED, SHEET_WORKERS, placed.row, params);
            }
        });
    }

    // ------------------------------------------------------------------ delete

    /** A tagged row of the section as the delete planner sees it. */
    record TaggedRow(Long id, Long jobId, LocalDateTime updated) {
    }

    /** One delete unit: an assignment ({@code assignment = true}) or a bar. */
    record DeleteUnit(boolean assignment, Long id) {
    }

    /**
     * FOR-05-04c (Requirements 12.1, 13.2, 16.1): the assignments and bars of the project's schedule tagged
     * {@code SCHEDULE} are split by {@link EditedAfterImportPartitioner}; the unedited ones are deleted
     * (assignments first, then bars), one per unit, and the edited ones are kept and listed.
     */
    @Override
    public DeletePlan delete(SectionContext context) {
        Map<Long, LocalDateTime> finished = new HashMap<>();
        Function<Long, LocalDateTime> finishedAt = jobId -> finished.computeIfAbsent(jobId, id -> jobDao
                .findById(id).map(GdriveImportJobEntity::getFinishedAt).orElse(null));
        record Loaded(List<TaggedRow> assignments, List<TaggedRow> bars) {
        }
        Loaded loaded = tx.execute(status -> {
            ProjectScheduleEntity schedule = scheduleDao.findByProjectId(context.projectId()).orElse(null);
            if (schedule == null) {
                return new Loaded(List.of(), List.of());
            }
            List<TaggedRow> assignments = assignmentDao.findByScheduleId(schedule.getId()).stream()
                    .filter(this::isOwnTag)
                    .map(a -> new TaggedRow(a.getId(), a.getImportJobId(), a.getUpdatedDate())).toList();
            List<TaggedRow> bars = barDao.findByScheduleId(schedule.getId()).stream()
                    .filter(this::isOwnTag)
                    .map(b -> new TaggedRow(b.getId(), b.getImportJobId(), b.getUpdatedDate())).toList();
            return new Loaded(assignments, bars);
        });
        return planDelete(loaded.assignments(), loaded.bars(), finishedAt, this::deleteUnit);
    }

    /** Pure planning of the delete step; {@code deleter} runs one unit. */
    static DeletePlan planDelete(List<TaggedRow> assignments, List<TaggedRow> bars,
                                 Function<Long, LocalDateTime> finishedAt,
                                 Function<DeleteUnit, UnitOutcome> deleter) {
        var a = EditedAfterImportPartitioner.partition(assignments, TaggedRow::jobId, TaggedRow::updated,
                finishedAt);
        var b = EditedAfterImportPartitioner.partition(bars, TaggedRow::jobId, TaggedRow::updated, finishedAt);
        List<DeleteUnit> units = new ArrayList<>();
        a.toDelete().forEach(r -> units.add(new DeleteUnit(true, r.id())));
        b.toDelete().forEach(r -> units.add(new DeleteUnit(false, r.id())));
        List<KeptRecord> kept = new ArrayList<>();
        a.kept().forEach(r -> kept.add(KeptRecord.editedAfterImport(ENTITY_ASSIGNMENT, r.id())));
        b.kept().forEach(r -> kept.add(KeptRecord.editedAfterImport(ENTITY_BAR, r.id())));
        List<DeleteUnit> frozen = List.copyOf(units);
        return DeletePlan.of(frozen.size(), kept, i -> deleter.apply(frozen.get(i)));
    }

    private boolean isOwnTag(ImportTagged row) {
        return row.getImportJobId() != null && code().name().equals(row.getImportSectionCode());
    }

    private UnitOutcome deleteUnit(DeleteUnit unit) {
        Boolean deleted = tx.execute(status -> {
            ProjectScheduleEntity schedule;
            if (unit.assignment()) {
                ProjectScheduleAssignmentEntity row = assignmentDao.findById(unit.id()).orElse(null);
                if (row == null) {
                    return false;
                }
                schedule = row.getSchedule();
                assignmentDao.delete(row);
            } else {
                ProjectScheduleBarEntity row = barDao.findById(unit.id()).orElse(null);
                if (row == null) {
                    return false;
                }
                schedule = row.getSchedule();
                schedule.getBars().remove(row);
                barDao.delete(row);
            }
            entityManager.flush();
            // A committed change moves the schedule version, so an open stale view gets a conflict.
            entityManager.lock(schedule, LockModeType.OPTIMISTIC_FORCE_INCREMENT);
            return true;
        });
        return Boolean.TRUE.equals(deleted) ? UnitOutcome.SUCCEEDED : UnitOutcome.SKIPPED;
    }

    // ------------------------------------------------------------------ tagging

    private Set<Long> barIds(Long projectId) {
        return scheduleDao.findByProjectId(projectId)
                .map(s -> barDao.findByScheduleId(s.getId()).stream().map(ProjectScheduleBarEntity::getId)
                        .collect(Collectors.toSet()))
                .orElse(Set.of());
    }

    private Set<Long> assignmentIds(Long projectId) {
        return scheduleDao.findByProjectId(projectId)
                .map(s -> assignmentDao.findByScheduleId(s.getId()).stream()
                        .map(ProjectScheduleAssignmentEntity::getId).collect(Collectors.toSet()))
                .orElse(Set.of());
    }

    /**
     * Tags the bars the service call just created (Requirement 12.1). The provenance columns are insert-only
     * ({@code updatable = false}) and the service has already inserted the rows, so the tag is written with a
     * targeted update in the same transaction.
     */
    private void tagNewBars(SectionContext context, Long projectId, Set<Long> before) {
        entityManager.flush();
        scheduleDao.findByProjectId(projectId).ifPresent(s -> {
            for (ProjectScheduleBarEntity bar : barDao.findByScheduleId(s.getId())) {
                if (!before.contains(bar.getId()) && bar.getImportJobId() == null) {
                    tag(bar, context);
                    updateTag("project_schedule_bars", bar.getId(), bar);
                }
            }
        });
    }

    private void tagNewAssignments(SectionContext context, Long projectId, Set<Long> before) {
        entityManager.flush();
        scheduleDao.findByProjectId(projectId).ifPresent(s -> {
            for (ProjectScheduleAssignmentEntity row : assignmentDao.findByScheduleId(s.getId())) {
                if (!before.contains(row.getId()) && row.getImportJobId() == null) {
                    tag(row, context);
                    updateTag("project_schedule_assignments", row.getId(), row);
                }
            }
        });
    }

    private void updateTag(String table, Long id, ImportTagged row) {
        entityManager.createNativeQuery("UPDATE " + table
                        + " SET import_job_id = :jobId, import_section_code = :code WHERE id = :id")
                .setParameter("jobId", row.getImportJobId())
                .setParameter("code", row.getImportSectionCode())
                .setParameter("id", id).executeUpdate();
    }

    static void reportAlreadyPresent(SectionContext context, int row, Map<String, Object> params) {
        if (ReportCodes.isKnown(ALREADY_PRESENT)) {
            context.report().entry(ALREADY_PRESENT, SHEET, row, params);
        }
    }

    /** The section's effective mode: its {@code mode_override}, else the job's mode, else the initial import. */
    private GdriveImportMode effectiveMode(SectionContext context) {
        if (context.jobId() == null) {
            return GdriveImportMode.INITIAL_IMPORT;
        }
        GdriveImportMode jobMode = jobDao.findById(context.jobId()).map(j -> j.effectiveMode())
                .orElse(GdriveImportMode.INITIAL_IMPORT);
        return sectionDao.findByJobIdAndCode(context.jobId(), code().name())
                .map(s -> s.effectiveMode(jobMode)).orElse(jobMode);
    }

    // ------------------------------------------------------------------ pure helpers

    /**
     * The half-day position of a bar. The schedule grid is 1-based: half-day 1 is the first half of the first
     * day. {@code start} is the offset of the {@code Start} date from the anchor in half-days plus one (a date
     * before the anchor is clamped to 1); {@code duration} is the span from {@code Start} to {@code End} in
     * half-days, at least one (an {@code End} equal to or before the {@code Start} gives the shortest bar).
     *
     * @return {@code {startHalfDays, durationHalfDays}}
     */
    public static int[] halfDays(LocalDate anchor, LocalDate start, LocalDate end) {
        long offset = ChronoUnit.DAYS.between(anchor, start) * 2;
        int startHalf = (int) Math.max(1, Math.min(offset + 1, Integer.MAX_VALUE - 1));
        long span = ChronoUnit.DAYS.between(start, end) * 2;
        int duration = (int) Math.max(1, Math.min(span, Integer.MAX_VALUE - 1));
        return new int[] {startHalf, duration};
    }

    /** {@code true} when the category has days or a value, so it gets a bar. */
    static boolean hasWork(ScheduleCategory category) {
        boolean days = category.days() != null && category.days().signum() != 0;
        BigDecimal value = category.total() != null ? category.total()
                : orZero(category.contract()).add(orZero(category.changes()));
        return days || value.signum() != 0;
    }

    /**
     * The Gantt run agrees with the dates when it starts on {@code Start} and ends on {@code End}, or on the
     * day before it (a grid that marks the worked days only, with an exclusive {@code End}).
     */
    static boolean ganttAgrees(LocalDate start, LocalDate end, LocalDate from, LocalDate to) {
        if (from == null || to == null) {
            return false;
        }
        return from.equals(start) && (to.equals(end) || to.equals(end.minusDays(1)));
    }

    static Long categoryId(List<WorkCategoryEntity> catalog, ScheduleCategory category) {
        String wanted = WorkMatcher.normalizeName(category.name());
        for (WorkCategoryEntity c : catalog) {
            if (!wanted.isEmpty() && wanted.equals(WorkMatcher.normalizeName(c.getNamePL()))) {
                return c.getId();
            }
        }
        for (WorkCategoryEntity c : catalog) {
            if (category.no() != null && category.no().equals(c.getOrderNo())) {
                return c.getId();
            }
        }
        return null;
    }

    private static BigDecimal orZero(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
