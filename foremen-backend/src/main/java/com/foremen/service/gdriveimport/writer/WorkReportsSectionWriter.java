package com.foremen.service.gdriveimport.writer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.foremen.controller.model.WorkReportRoomModel;
import com.foremen.dao.EstimateLineDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.ProjectMemberDao;
import com.foremen.dao.WorkItemDao;
import com.foremen.dao.WorkReportDao;
import com.foremen.dao.model.EstimateLineEntity;
import com.foremen.dao.model.EstimateLineRoomQtyEntity;
import com.foremen.dao.model.ProjectMemberEntity;
import com.foremen.dao.model.WorkCategoryEntity;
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
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionFailedException;
import com.foremen.service.gdriveimport.section.SectionWriter;
import com.foremen.service.gdriveimport.section.UnitOutcome;
import com.foremen.service.gdriveimport.writer.WorkMatcher.CatalogWork;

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
 *   <li>the period is the {@code Start}/{@code End} of the work category, {@code performedTo} clipped to today
 *       ({@link #clipPeriod}); a category without dates uses the project start and is listed as
 *       {@code scheduleWithoutDates};</li>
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

    /** Quantity tolerance of the comparison with {@code Progres}. */
    static final BigDecimal QTY_TOLERANCE = new BigDecimal("0.01");
    static final int QTY_SCALE = 3;

    /** A worker sheet line to report. */
    public record LineUnit(Worker worker, WorkerLine line) {
    }

    /** The progress of one work on {@code Oferta}: quantity and sheet row. */
    record Progress(BigDecimal qty, int row, String name) {
    }

    /** The parsed units and the running figures of the section. */
    public static final class Plan {
        final List<LineUnit> lines;
        final WorkMatcher matcher;
        final Map<String, String[]> ofertaByRu;
        final Map<String, OfertaLine> ofertaLineByRu;
        final Map<Integer, ScheduleCategory> categories;
        final Map<Long, Progress> progressByWork;
        final Map<Long, BigDecimal> reportedByWork = new HashMap<>();
        int matched;
        int created;

        Plan(List<LineUnit> lines, WorkMatcher matcher, Map<String, String[]> ofertaByRu,
             Map<String, OfertaLine> ofertaLineByRu, Map<Integer, ScheduleCategory> categories,
             Map<Long, Progress> progressByWork) {
            this.lines = lines;
            this.matcher = matcher;
            this.ofertaByRu = ofertaByRu;
            this.ofertaLineByRu = ofertaLineByRu;
            this.categories = categories;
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
    private final TransactionTemplate tx;

    public WorkReportsSectionWriter(WorkReportService reportService, WorkReportDao reportDao,
                                    EstimateLineDao estimateLineDao, ProjectDao projectDao,
                                    ProjectMemberDao memberDao, WorkItemDao workItemDao,
                                    PlatformTransactionManager transactionManager) {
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
        WorkMatcher matcher = new WorkMatcher(catalogWorks());
        List<OfertaLine> oferta = WorkerLineSupport.ofertaLines(context);

        Map<String, OfertaLine> byRu = new HashMap<>();
        Map<Long, Progress> progress = new LinkedHashMap<>();
        for (OfertaLine l : oferta) {
            String key = WorkMatcher.normalizeName(l.nameRu());
            if (!key.isEmpty()) {
                byRu.putIfAbsent(key, l);
            }
            if (l.progressQty() != null) {
                matcher.match(l.lp(), l.namePl(), l.nameRu()).ifPresent(m -> progress.merge(m.work().id(),
                        new Progress(l.progressQty(), l.row() == null ? 0 : l.row(), l.nameRu()),
                        (a, b) -> new Progress(a.qty().add(b.qty()), a.row(), a.name())));
            }
        }
        Map<Integer, ScheduleCategory> categories = new HashMap<>();
        try {
            var schedule = context.parse(ParseGroup.HARMONOGRAM_PRAC);
            if (schedule != null && schedule.ok() && schedule.data() != null) {
                for (ScheduleCategory c : schedule.dataAs(HarmonogramPracData.class).categories()) {
                    if (c.no() != null) {
                        categories.putIfAbsent(c.no(), c);
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // no category dates: the project start is used with a warning
        }
        List<LineUnit> lines = new ArrayList<>();
        for (Worker w : workers.workers()) {
            for (WorkerLine line : w.lines()) {
                if (line.qty() != null && line.qty().signum() > 0 && line.nameRu() != null
                        && !line.nameRu().isBlank()) {
                    lines.add(new LineUnit(w, line));
                }
            }
        }
        return new Plan(lines, matcher, WorkerLineSupport.ofertaIndex(context), byRu, categories, progress);
    }

    private List<CatalogWork> catalogWorks() {
        return tx.execute(status -> {
            List<CatalogWork> out = new ArrayList<>();
            workItemDao.findAll().forEach(w -> {
                if (w.isActive()) {
                    out.add(new CatalogWork(w.getId(), w.getCode(), w.getNamePL(), w.getNameRU()));
                }
            });
            return out;
        });
    }

    // ------------------------------------------------------------------ units

    @Override
    public int total(Plan parsed) {
        return parsed.lines.size();
    }

    /** What one line needs from the database. */
    private record Target(Long workerId, boolean covered, List<Long> roomIds, List<BigDecimal> roomQtys,
                          Integer categoryNo, LocalDate projectStart) {
    }

    @Override
    public UnitOutcome writeUnit(SectionContext context, Plan plan, int index) {
        LineUnit unit = plan.lines.get(index);
        WorkerLine line = unit.line();
        Long projectId = context.projectId();
        int row = line.row() == null ? 0 : line.row();
        String sheet = unit.worker().sheet() == null ? unit.worker().name() : unit.worker().sheet();

        Optional<WorkMatcher.Match> match = WorkerLineSupport.match(plan.matcher, plan.ofertaByRu, line.nameRu());
        if (match.isEmpty()) {
            return UnitOutcome.SKIPPED; // listed as workerLineUnmatched by the schedule section
        }
        Long workItemId = match.get().work().id();
        OfertaLine oferta = plan.ofertaLineByRu.get(WorkMatcher.normalizeName(line.nameRu()));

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
            Integer categoryNo = oferta != null && oferta.category() != null ? oferta.category()
                    : category == null ? null : category.getOrderNo();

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
            LocalDate start = projectDao.findById(projectId).map(p -> p.getStartDate()).orElse(null);
            return new Target(workerId, covered, cells.stream().map(c -> c.getRoom().getId()).toList(),
                    cells.stream().map(EstimateLineRoomQtyEntity::getQuantity).toList(), categoryNo, start);
        });
        if (target == null || target.roomIds().isEmpty() || target.workerId() == null || !target.covered()) {
            return UnitOutcome.SKIPPED;
        }
        plan.matched++;

        LocalDate today = LocalDate.now();
        ScheduleCategory category = target.categoryNo() == null ? null : plan.categories.get(target.categoryNo());
        boolean dated = category != null && category.start() != null && category.end() != null;
        LocalDate[] period = clipPeriod(dated ? category.start() : null, dated ? category.end() : null,
                target.projectStart(), today);
        if (!dated) {
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("category", category != null ? category.name() : String.valueOf(target.categoryNo()));
            params.put("worker", unit.worker().name());
            context.report().entry(ReportCodes.SCHEDULE_WITHOUT_DATES, sheet, row, params);
        }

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
        reportService.createImported(projectId, workItemId, target.workerId(), period[0], period[1], line.price(),
                null, rows);
        plan.created++;
        plan.reportedByWork.merge(workItemId, total, BigDecimal::add);
        return dated ? UnitOutcome.SUCCEEDED : UnitOutcome.WARNED;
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
        out.add(new Checkpoint(CHECKPOINT_QUANTITIES, within >= compared ? "PASSED" : "WARNED", within, compared,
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

    /**
     * The report period: {@code Start}/{@code End} of the category with {@code End} (and so the whole period)
     * not later than {@code today}. Without dates the project start (today when it is unknown) is used for both.
     *
     * @return {@code {performedFrom, performedTo}}, {@code from <= to <= today}
     */
    public static LocalDate[] clipPeriod(LocalDate start, LocalDate end, LocalDate projectStart, LocalDate today) {
        LocalDate from = start;
        LocalDate to = end;
        if (from == null || to == null) {
            LocalDate day = projectStart != null ? projectStart : today;
            from = day;
            to = day;
        }
        if (to.isAfter(today)) {
            to = today;
        }
        if (from.isAfter(to)) {
            from = to;
        }
        return new LocalDate[] {from, to};
    }
}
