package com.foremen.service.gdriveimport.writer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import com.foremen.service.gdriveimport.validate.Tolerances;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.dao.EstimateDao;
import com.foremen.dao.EstimateLineDao;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.GdriveImportSectionDao;
import com.foremen.dao.RoomDao;
import com.foremen.dao.WorkItemDao;
import com.foremen.dao.model.EstimateEntity;
import com.foremen.dao.model.EstimateLineEntity;
import com.foremen.dao.model.EstimateLineRoomQtyEntity;
import com.foremen.dao.model.GdriveImportMode;
import com.foremen.service.estimate.CellAiMeta;
import com.foremen.service.estimate.CellMetaInput;
import com.foremen.service.estimate.CellMetaOverlay;
import com.foremen.service.estimate.EstimateAssignmentService;
import com.foremen.service.estimate.EstimateAssignmentService.EditKind;
import com.foremen.service.estimate.EstimateAssignmentService.StagedEdit;
import com.foremen.service.estimate.LabourPriceAdjustmentScope;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.dao.model.DecisionEntity;
import com.foremen.service.gdriveimport.decision.DecisionCandidates;
import com.foremen.service.gdriveimport.decision.DecisionRequiredException;
import com.foremen.service.gdriveimport.decision.GdriveImportDecisionService;
import com.foremen.service.gdriveimport.decision.ReferenceTotal;
import com.foremen.service.gdriveimport.parse.DecisionRequest;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel.DodatkoweData;
import com.foremen.service.gdriveimport.parse.ParseModel.SumaData;
import com.foremen.service.gdriveimport.parse.ParseOutcome;
import com.foremen.service.gdriveimport.parse.ParseModel.OfertaData;
import com.foremen.service.gdriveimport.parse.ParseModel.OfertaLine;
import com.foremen.service.gdriveimport.report.ReportCodes;
import com.foremen.service.gdriveimport.section.DeletePlan;
import com.foremen.service.gdriveimport.section.DeletePlan.KeptRecord;
import com.foremen.service.gdriveimport.section.EditedAfterImportPartitioner;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionFailedException;
import com.foremen.service.gdriveimport.section.SectionWriter;
import com.foremen.service.gdriveimport.section.UnitOutcome;
import com.foremen.service.gdriveimport.writer.WorkMatcher.CatalogWork;
import com.foremen.service.gdriveimport.writer.WorkMatcher.Match;

/**
 * FOR-05-04b task 4.3 (Requirements 6.1 to 6.5, 7.5, 21.1) - the {@code ESTIMATE} section. One unit per
 * {@code Oferta} row with a contract quantity above zero. A unit:
 * <ol>
 *   <li>matches the row to a catalog work ({@link WorkMatcher}: code, Polish name, Russian name); a row that
 *       does not match, or whose work was already written by an earlier row, is skipped and listed as
 *       {@code unmatchedWorks} with its value;</li>
 *   <li>assigns the work to the rooms through {@link EstimateAssignmentService#applyAiAssignments} (the path of
 *       "assign work": volume resolver, frozen labour price, line numbering and the material lines seeded from
 *       the consumption norms) and stores the workbook quantity of every cell as a manual quantity. The
 *       per-room quantities come from the room columns of {@code Oferta}; a row without them is split by floor
 *       area for an area unit, otherwise it goes to the first room with a {@code quantityToFirstRoom} warning;</li>
 *   <li>when the workbook price differs from the frozen catalog price, applies the labour price adjustment
 *       for that work (design F1: the mechanism takes a percentage per work item, so the percentage is derived
 *       from the two prices and the absolute prices are kept in the cell's price block) and lists
 *       {@code priceDifference}. Catalog prices are never changed;</li>
 *   <li>writes the per-cell AI marker: origin {@code JOB}, rationale {@code import.sheetRow|sheet=..|row=..|matchBy=..}
 *       (a code with parameters, translated by the UI), and the source {@code Oferta} with the row as the page.</li>
 * </ol>
 * After the last unit the checkpoints compare the effective estimate total with the parsed contract total
 * ({@code reconciliation.estimateTotalMismatch} when they differ over the tolerance).
 *
 * <p>FOR-05-04c task 10.2 (Requirements 12.1, 13.2, 15.3, 16.1, 17.2, 17.3; design A9):
 * <ul>
 *   <li><b>Provenance.</b> Estimate lines and their room quantities have no {@code import_job_id} /
 *       {@code import_section_code} columns (design A9 and changeset 421 do not list them), so
 *       {@link #tag} is not called. A cell written by this section is recognised by its AI marker
 *       (origin {@code JOB}, rationale {@code import.sheetRow|...}), which {@link #apply} always writes.</li>
 *   <li><b>Delete.</b> {@link #delete} plans one unit per estimate line that holds imported cells. A line is
 *       kept (reported as edited after import) when it also holds a cell this section did not write, or when
 *       the line or one of its imported cells was modified after the baseline job finished. The baseline is the
 *       earliest finished write job of the current chain (see {@link #baselineOf}), because the cell does not
 *       store its job id. A unit unassigns the imported cells through
 *       {@link EstimateAssignmentService#unassign}, which removes the line once it has no rooms.</li>
 *   <li><b>Add.</b> When the section's effective mode is {@code IMPORT_AND_ADD} (also when a
 *       {@code mode_override} downgraded the row to it, Requirement 15.3) a row whose work already has a line
 *       is skipped and reported as {@code alreadyPresent}. Other modes behave as before.</li>
 * </ul>
 */
@Component
public class EstimateSectionWriter implements SectionWriter<EstimateSectionWriter.Plan> {

    public static final String SHEET = "Oferta";
    /** Row of the contract total on {@code Oferta}. */
    static final int TOTAL_ROW = 3;
    public static final String RATIONALE_CODE = "import.sheetRow";
    public static final String VOLUME_REASON_CODE = "import.workbookQuantity";
    public static final String PRICE_REASON_CODE = "import.workbookPrice";
    public static final String CHECKPOINT_LINES_CREATED = "linesCreated";
    public static final String CHECKPOINT_MATCHED_BY_CODE = "linesMatchedByCode";
    public static final String CHECKPOINT_TOTAL = "totalMatchesSuma";
    public static final String CHECKPOINT_PRICES = "pricesMatchCatalog";
    public static final String CHECKPOINT_AI_META = "aiMetaWritten";
    public static final String REASON_NOT_IN_CATALOG = "notInCatalog";
    public static final String REASON_DUPLICATE_WORK = "duplicateWork";
    /** Report code of a row skipped because the natural key already exists (Requirement 17.2). */
    public static final String ALREADY_PRESENT = "alreadyPresent";
    /** Entity type named in a kept-record entry of the delete step. */
    public static final String KEPT_ENTITY_TYPE = "ESTIMATE_LINE";

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal PRICE_EPSILON = new BigDecimal("0.005");

    /** A room of the project as the distribution sees it. */
    public record RoomRef(Long id, String label, BigDecimal floorArea) {
    }

    /** The quantity of one cell. */
    public record CellQty(RoomRef room, BigDecimal quantity) {
    }

    /**
     * Where a row's quantity goes.
     *
     * @param proportional      the total was split by floor area
     * @param toFirstRoom       no per-room quantities and no area to split by: all in the first room
     * @param remainderToFirst  a part of the total had no room column; it was added to the first cell
     */
    public record Distribution(List<CellQty> cells, boolean proportional, boolean toFirstRoom,
                               boolean remainderToFirst) {
    }

    /** The parsed rows, the project rooms, the catalog matcher and the running figures of the section. */
    public static final class Plan {
        final OfertaData data;
        final List<OfertaLine> lines;
        final List<RoomRef> rooms;
        final WorkMatcher matcher;
        final Set<Long> usedWorks = new HashSet<>();
        /** Natural-key index (work item ids); {@code null} when the mode does not skip existing items. */
        NaturalKeyIndex<Long> existing;
        int alreadyPresent;
        int created;
        int matchedByCode;
        int atCatalogPrice;
        BigDecimal unmatchedValue = BigDecimal.ZERO;
        /** FOR-05-04c (Requirement 25.5): the total the user chose, or {@code null}. Changes no figure here. */
        BigDecimal referenceTotal;

        Plan(OfertaData data, List<OfertaLine> lines, List<RoomRef> rooms, WorkMatcher matcher) {
            this.data = data;
            this.lines = lines;
            this.rooms = rooms;
            this.matcher = matcher;
        }

        public List<OfertaLine> lines() {
            return lines;
        }

        public BigDecimal unmatchedValue() {
            return unmatchedValue;
        }

        /** The total chosen in the {@code ESTIMATE_TOTAL} decision, or {@code null} when there was none. */
        public BigDecimal referenceTotal() {
            return referenceTotal;
        }
    }

    private record Applied(BigDecimal catalogPrice, boolean priceDiffers, boolean priceApplied) {
    }

    private final EstimateAssignmentService assignmentService;
    private final CellMetaOverlay metaOverlay;
    private final EstimateDao estimateDao;
    private final EstimateLineDao estimateLineDao;
    private final GdriveImportJobDao jobDao;
    private final GdriveImportSectionDao sectionDao;
    private final RoomDao roomDao;
    private final WorkItemDao workItemDao;
    private final GdriveImportProperties properties;
    private final TransactionTemplate tx;
    private final GdriveImportDecisionService decisionService;

    public EstimateSectionWriter(EstimateAssignmentService assignmentService, CellMetaOverlay metaOverlay,
                                 EstimateDao estimateDao, EstimateLineDao estimateLineDao,
                                 GdriveImportJobDao jobDao, GdriveImportSectionDao sectionDao, RoomDao roomDao,
                                 WorkItemDao workItemDao, GdriveImportProperties properties,
                                 PlatformTransactionManager transactionManager) {
        this(assignmentService, metaOverlay, estimateDao, estimateLineDao, jobDao, sectionDao, roomDao,
                workItemDao, properties, transactionManager, null);
    }

    @Autowired
    public EstimateSectionWriter(EstimateAssignmentService assignmentService, CellMetaOverlay metaOverlay,
                                 EstimateDao estimateDao, EstimateLineDao estimateLineDao,
                                 GdriveImportJobDao jobDao, GdriveImportSectionDao sectionDao, RoomDao roomDao,
                                 WorkItemDao workItemDao, GdriveImportProperties properties,
                                 PlatformTransactionManager transactionManager,
                                 GdriveImportDecisionService decisionService) {
        this.decisionService = decisionService;
        this.assignmentService = assignmentService;
        this.metaOverlay = metaOverlay;
        this.estimateDao = estimateDao;
        this.estimateLineDao = estimateLineDao;
        this.jobDao = jobDao;
        this.sectionDao = sectionDao;
        this.roomDao = roomDao;
        this.workItemDao = workItemDao;
        this.properties = properties;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Override
    public GdriveImportSectionCode code() {
        return GdriveImportSectionCode.ESTIMATE;
    }

    /**
     * FOR-05-04c (Requirements 24.2, 24.10): runs before the delete step, so a replace stops before it deletes
     * anything while a money-total decision is open.
     */
    @Override
    public void precheck(SectionContext context) {
        decidedTotal(context);
    }

    /**
     * The total chosen by the user: {@code null} when the group needs no decision, the resolved amount when the
     * job holds a resolved {@code ESTIMATE_TOTAL}.
     *
     * @throws DecisionRequiredException when a decision is needed and none is resolved
     */
    private BigDecimal decidedTotal(SectionContext context) {
        // Before the group is parsed, so its validator results are recorded as decidedByUser (Requirement 25.5d).
        if (decisionService != null) {
            decisionService.resolvedFor(context.jobId(), DecisionCandidates.ESTIMATE_TOTAL)
                    .ifPresent(d -> context.decided(d.getDecisionCode(), d.getChosenCode()));
        }
        ParseOutcome outcome = context.parseOwnOutcome(ParseGroup.OFERTA);
        if (outcome.decision().isEmpty()) {
            return null;
        }
        DecisionRequest request = outcome.decision().get();
        Optional<DecisionEntity> resolved = decisionService == null ? Optional.empty()
                : decisionService.resolvedFor(context.jobId(), request.code());
        if (resolved.isPresent()) {
            return ReferenceTotal.of(resolved.get());
        }
        OfertaData oferta = outcome.result().dataAs(OfertaData.class);
        DecisionCandidates.Result candidates = DecisionCandidates.buildEstimateTotal(oferta,
                referenceData(context, ParseGroup.SUMA, SumaData.class),
                referenceData(context, ParseGroup.DODATKOWE, DodatkoweData.class), Tolerances.from(properties));
        throw new DecisionRequiredException(code().name(), request, candidates, DecisionCandidates.UNIT_MONEY);
    }

    /** A reference group's data from the job cache, or {@code null} when it is not available. */
    private static <T extends com.foremen.service.gdriveimport.parse.ParseModel.ParseData> T referenceData(
            SectionContext context, ParseGroup group, Class<T> type) {
        try {
            var result = context.parse(group);
            return result == null || !result.ok() || result.data() == null ? null : result.dataAs(type);
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    public Plan parse(SectionContext context) {
        BigDecimal decided = decidedTotal(context);
        var result = context.parseOwn(ParseGroup.OFERTA);
        if (result == null || !result.ok() || result.data() == null) {
            throw new SectionFailedException("error.gdriveImport.parseFailed");
        }
        OfertaData data = result.dataAs(OfertaData.class);
        List<OfertaLine> lines = data.lines().stream()
                .filter(l -> l.qty() != null && l.qty().signum() > 0).toList();
        List<RoomRef> rooms = tx.execute(status -> roomDao.findByProjectId(context.projectId()).stream()
                .map(r -> new RoomRef(r.getId(), r.getLabel(), r.getFloorArea())).toList());
        if (rooms == null || rooms.isEmpty()) {
            throw new SectionFailedException("error.gdriveImport.noRooms");
        }
        List<CatalogWork> catalog = tx.execute(status -> {
            List<CatalogWork> out = new ArrayList<>();
            workItemDao.findAll().forEach(w -> {
                if (w.isActive()) {
                    out.add(new CatalogWork(w.getId(), w.getCode(), w.getNamePL(), w.getNameRU()));
                }
            });
            return out;
        });
        Plan plan = new Plan(data, lines, rooms, new WorkMatcher(catalog));
        plan.referenceTotal = decided;
        if (effectiveMode(context) == GdriveImportMode.IMPORT_AND_ADD) {
            plan.existing = tx.execute(status -> NaturalKeyIndexes.Estimate.load(estimateLineDao,
                    context.projectId()));
        }
        return plan;
    }

    @Override
    public int total(Plan parsed) {
        return parsed.lines().size();
    }

    @Override
    public UnitOutcome writeUnit(SectionContext context, Plan plan, int index) {
        OfertaLine line = plan.lines.get(index);
        int row = line.row() == null ? 0 : line.row();
        Optional<Match> match = plan.matcher.match(line.lp(), line.namePl(), line.nameRu());
        if (match.isEmpty() || plan.usedWorks.contains(match.get().work().id())) {
            BigDecimal lost = valueOf(line);
            plan.unmatchedValue = plan.unmatchedValue.add(lost);
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("lp", line.lp());
            params.put("name", line.namePl() != null ? line.namePl() : line.nameRu());
            params.put("quantity", line.qty());
            params.put("value", lost);
            params.put("reason", match.isEmpty() ? REASON_NOT_IN_CATALOG : REASON_DUPLICATE_WORK);
            context.report().entry(ReportCodes.UNMATCHED_WORKS, SHEET, row, params);
            return UnitOutcome.SKIPPED;
        }
        CatalogWork work = match.get().work();
        if (plan.existing != null && plan.existing.exists(work.id())) {
            plan.alreadyPresent++;
            plan.usedWorks.add(work.id());
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("lp", line.lp());
            params.put("name", line.namePl() != null ? line.namePl() : line.nameRu());
            params.put("workItemId", work.id());
            if (ReportCodes.isKnown(ALREADY_PRESENT)) {
                context.report().entry(ALREADY_PRESENT, SHEET, row, params);
            }
            return UnitOutcome.SKIPPED;
        }
        Distribution distribution = distribute(line, plan.rooms, isAreaUnit(line.unit()),
                properties.toleranceQuantity());
        BigDecimal workbookPrice = unitPrice(line);

        Applied applied = tx.execute(status -> apply(context, line, row, work, match.get(), distribution,
                workbookPrice));

        plan.usedWorks.add(work.id());
        plan.created++;
        if (match.get().method() == WorkMatcher.Method.CODE) {
            plan.matchedByCode++;
        }
        if (!applied.priceDiffers()) {
            plan.atCatalogPrice++;
        }
        if (applied.priceDiffers()) {
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("lp", line.lp());
            params.put("workbookPrice", workbookPrice);
            params.put("catalogPrice", applied.catalogPrice());
            params.put("unitDifference", workbookPrice.subtract(applied.catalogPrice()));
            params.put("quantity", line.qty());
            params.put("difference", workbookPrice.subtract(applied.catalogPrice()).multiply(line.qty())
                    .setScale(2, RoundingMode.HALF_UP));
            params.put("applied", applied.priceApplied());
            context.report().entry(ReportCodes.PRICE_DIFFERENCE, SHEET, row, params);
        }
        if (distribution.toFirstRoom() || distribution.remainderToFirst()) {
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("lp", line.lp());
            params.put("room", distribution.cells().get(0).room().label());
            params.put("quantity", distribution.cells().get(0).quantity());
            context.report().entry(ReportCodes.QUANTITY_TO_FIRST_ROOM, SHEET, row, params);
        }
        boolean warned = applied.priceDiffers() || distribution.toFirstRoom() || distribution.remainderToFirst();
        return warned ? UnitOutcome.WARNED : UnitOutcome.SUCCEEDED;
    }

    /** One unit inside its transaction: assign, set quantities, adjust the price, write the cell markers. */
    private Applied apply(SectionContext context, OfertaLine line, int row, CatalogWork work, Match match,
                          Distribution distribution, BigDecimal workbookPrice) {
        Long projectId = context.projectId();
        List<StagedEdit> edits = new ArrayList<>();
        for (CellQty cell : distribution.cells()) {
            edits.add(StagedEdit.assign(work.id(), cell.room().id(), null));
        }
        for (CellQty cell : distribution.cells()) {
            edits.add(new StagedEdit(EditKind.SET_QUANTITY, work.id(), cell.room().id(), null, null, null, null,
                    null, null, cell.quantity()));
        }
        EstimateEntity estimate = assignmentService.applyAiAssignments(projectId, edits, null);

        EstimateLineEntity estimateLine = lineOf(estimate, work.id());
        BigDecimal catalogPrice = estimateLine == null || estimateLine.getUnitPrice() == null
                ? BigDecimal.ZERO : estimateLine.getUnitPrice();
        boolean differs = workbookPrice != null
                && workbookPrice.subtract(catalogPrice).abs().compareTo(PRICE_EPSILON) > 0;
        boolean applied = false;
        if (differs && catalogPrice.signum() > 0) {
            BigDecimal pct = workbookPrice.divide(catalogPrice, 12, RoundingMode.HALF_UP)
                    .subtract(BigDecimal.ONE).multiply(HUNDRED).setScale(10, RoundingMode.HALF_UP);
            estimate = assignmentService.applyAiAssignments(projectId,
                    List.of(StagedEdit.adjustLabourPrice(LabourPriceAdjustmentScope.WORK_ITEM, work.id(), pct)),
                    null);
            applied = true;
        }

        String rationale = RATIONALE_CODE + "|sheet=" + SHEET + "|row=" + row + "|matchBy=" + match.method().name();
        List<CellMetaInput> metas = new ArrayList<>();
        for (CellQty cell : distribution.cells()) {
            metas.add(new CellMetaInput(work.code(), cell.room().id(), "JOB", null, rationale, VOLUME_REASON_CODE,
                    "CONFIRMED", null, SHEET, row, differs ? PRICE_REASON_CODE : null, true));
        }
        metaOverlay.apply(estimate, projectId, metas);
        return new Applied(catalogPrice, differs, applied);
    }

    @Override
    public List<Checkpoint> checkpoints(SectionContext context, Plan plan) {
        record Totals(BigDecimal effective, int cells, int cellsWithMeta) {
        }
        Totals totals = tx.execute(status -> {
            EstimateEntity estimate = estimateDao.findByProjectId(context.projectId()).orElse(null);
            BigDecimal effective = BigDecimal.ZERO;
            int cells = 0;
            int withMeta = 0;
            if (estimate != null) {
                for (EstimateLineEntity line : estimate.getLines()) {
                    effective = effective.add(line.effectiveValueNet());
                    for (EstimateLineRoomQtyEntity q : line.getRoomQtys()) {
                        cells++;
                        if (q.getAiMeta() != null) {
                            withMeta++;
                        }
                    }
                }
            }
            return new Totals(effective, cells, withMeta);
        });

        BigDecimal parsedTotal = plan.data.contractTotal() != null ? plan.data.contractTotal()
                : plan.data.lines().stream().map(EstimateSectionWriter::valueOf)
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
        // FOR-05-04c (Requirement 25.5b): the chosen total is the expected value; no figure is adjusted to it.
        boolean decided = plan.referenceTotal != null;
        BigDecimal expected = (decided ? plan.referenceTotal : parsedTotal).setScale(2, RoundingMode.HALF_UP);
        BigDecimal actual = totals.effective().setScale(2, RoundingMode.HALF_UP);
        BigDecimal unmatched = plan.unmatchedValue.setScale(2, RoundingMode.HALF_UP);
        // Existing lines that were skipped keep their own quantities, so the contract total no longer applies.
        boolean totalComparable = plan.alreadyPresent == 0;
        Tolerances.Band totalBand = !totalComparable ? Tolerances.Band.PASS
                : Tolerances.from(properties).band(actual.subtract(expected), Tolerances.Unit.MONEY);
        boolean totalOk = totalBand == Tolerances.Band.PASS;

        List<Checkpoint> out = new ArrayList<>();
        int expectedLines = plan.lines.size() - plan.alreadyPresent;
        out.add(new Checkpoint(CHECKPOINT_LINES_CREATED, plan.created >= expectedLines ? "PASSED" : "WARNED",
                plan.created, expectedLines, Map.of("unmatched", expectedLines - plan.created)));
        out.add(new Checkpoint(CHECKPOINT_MATCHED_BY_CODE, plan.matchedByCode >= plan.created ? "PASSED" : "WARNED",
                plan.matchedByCode, plan.created, Map.of()));
        Map<String, Object> money = new LinkedHashMap<>();
        money.put("expected", expected);
        money.put("actual", actual);
        money.put("difference", actual.subtract(expected));
        money.put("unmatchedValue", unmatched);
        out.add(new Checkpoint(CHECKPOINT_TOTAL, !totalComparable ? "SKIPPED"
                : switch (totalBand) {
                    case PASS -> "PASSED";
                    case MINOR -> "WARNED";
                    case MAJOR -> decided ? "WARNED" : "FAILED";
                },
                totalOk ? 1 : 0, totalComparable ? 1 : 0, money));
        out.add(new Checkpoint(CHECKPOINT_PRICES, plan.atCatalogPrice >= plan.created ? "PASSED" : "WARNED",
                plan.atCatalogPrice, plan.created, Map.of()));
        out.add(new Checkpoint(CHECKPOINT_AI_META, totals.cellsWithMeta() >= totals.cells() ? "PASSED" : "WARNED",
                totals.cellsWithMeta(), totals.cells(), Map.of()));

        if (decided && !totalOk) {
            Map<String, Object> decidedParams = new LinkedHashMap<>(money);
            decidedParams.put("chosen", expected);
            decidedParams.put("written", actual);
            decidedParams.put("chosenCode", decisionService == null ? null
                    : decisionService.resolvedFor(context.jobId(), DecisionCandidates.ESTIMATE_TOTAL)
                            .map(DecisionEntity::getChosenCode).orElse(null));
            context.report().entry(ReportCodes.ESTIMATE_TOTAL_DECIDED, SHEET, TOTAL_ROW, decidedParams);
        } else if (totalBand == Tolerances.Band.MINOR) {
            Map<String, Object> minor = new LinkedHashMap<>(money);
            minor.put("subject", "estimateTotal");
            minor.put("amount", actual.subtract(expected).abs());
            context.report().entry(ReportCodes.VALIDATOR_MINOR_DEVIATION, SHEET, TOTAL_ROW, minor);
        } else if (!totalOk) {
            context.report().entry(ReportCodes.ESTIMATE_TOTAL_MISMATCH, SHEET, TOTAL_ROW, money);
        }
        return out;
    }

    // ------------------------------------------------------------------ delete (FOR-05-04c)

    /** An estimate line that holds cells written by this section. */
    record ImportedLine(Long lineId, Long workItemId, List<Long> roomIds, boolean foreignCells,
                        LocalDateTime updatedDate) {
    }

    /** A finished job of the project, as the baseline lookup sees it. */
    record JobRef(Long id, GdriveImportMode mode, LocalDateTime finishedAt) {
    }

    @Override
    public DeletePlan delete(SectionContext context) {
        Long projectId = context.projectId();
        List<ImportedLine> lines = tx.execute(status -> loadImportedLines(projectId));
        List<JobRef> history = tx.execute(status -> finishedJobs(context));
        JobRef baseline = baselineOf(history);
        Long baselineId = baseline == null ? context.jobId() : baseline.id();
        LocalDateTime finishedAt = baseline == null ? null : baseline.finishedAt();
        return planDelete(lines, baselineId, id -> Objects.equals(id, baselineId) ? finishedAt : null,
                line -> deleteLine(projectId, line));
    }

    /**
     * Splits the imported lines into the ones to delete and the ones to keep (Requirement 13.2). A line with a
     * cell this section did not write is kept without a date comparison; the others go through
     * {@link EditedAfterImportPartitioner}, all against the one baseline job. With no baseline
     * ({@code finishedAt} unknown) nothing can be proven unedited, so every line is kept.
     */
    static DeletePlan planDelete(List<ImportedLine> lines, Long baselineJobId,
                                 Function<Long, LocalDateTime> jobFinishedAt,
                                 Function<ImportedLine, UnitOutcome> deleter) {
        List<ImportedLine> candidates = lines.stream().filter(l -> !l.foreignCells()).toList();
        var parts = EditedAfterImportPartitioner.partition(candidates, l -> baselineJobId,
                ImportedLine::updatedDate, jobFinishedAt);
        List<KeptRecord> kept = new ArrayList<>();
        lines.stream().filter(ImportedLine::foreignCells)
                .forEach(l -> kept.add(KeptRecord.editedAfterImport(KEPT_ENTITY_TYPE, l.lineId())));
        parts.kept().forEach(l -> kept.add(KeptRecord.editedAfterImport(KEPT_ENTITY_TYPE, l.lineId())));
        List<ImportedLine> toDelete = parts.toDelete();
        return DeletePlan.of(toDelete.size(), kept, i -> deleter.apply(toDelete.get(i)));
    }

    /**
     * The job whose {@code finishedAt} is the "edited after import" baseline: the earliest job of the newest
     * chain of write jobs. The list is newest first. The walk stops after an {@code INITIAL_IMPORT} or
     * {@code IMPORT_AND_REPLACE} job (it starts a chain) and before a {@code DELETE_IMPORTED} job (everything
     * older was removed or kept on purpose). Taking the earliest job errs on the side of keeping data.
     */
    static JobRef baselineOf(List<JobRef> finishedJobsNewestFirst) {
        JobRef chosen = null;
        for (JobRef job : finishedJobsNewestFirst) {
            if (job.mode() == GdriveImportMode.DELETE_IMPORTED) {
                break;
            }
            chosen = job;
            if (job.mode() == GdriveImportMode.INITIAL_IMPORT || job.mode() == GdriveImportMode.IMPORT_AND_REPLACE) {
                break;
            }
        }
        return chosen;
    }

    /** Finished jobs of the project older than the current one that ran an {@code ESTIMATE} section, newest first. */
    private List<JobRef> finishedJobs(SectionContext context) {
        Long current = context.jobId();
        Long projectId = context.projectId();
        List<com.foremen.dao.model.GdriveImportJobEntity> jobs = new ArrayList<>(jobDao.findAll(
                (root, query, cb) -> cb.and(cb.equal(root.get("projectId"), projectId),
                        cb.isNotNull(root.get("finishedAt")), cb.lessThan(root.<Long>get("id"), current))));
        jobs.sort(Comparator.comparing(com.foremen.dao.model.GdriveImportJobEntity::getId).reversed());
        List<JobRef> out = new ArrayList<>();
        for (var job : jobs) {
            sectionDao.findByJobIdAndCode(job.getId(), code().name())
                    .ifPresent(s -> out.add(new JobRef(job.getId(), s.effectiveMode(job.effectiveMode()),
                            job.getFinishedAt())));
        }
        return out;
    }

    /** Lines that hold at least one cell this section wrote; runs inside a transaction. */
    private List<ImportedLine> loadImportedLines(Long projectId) {
        EstimateEntity estimate = estimateDao.findByProjectId(projectId).orElse(null);
        List<ImportedLine> out = new ArrayList<>();
        if (estimate == null || estimate.getLines() == null) {
            return out;
        }
        for (EstimateLineEntity line : estimate.getLines()) {
            List<Long> imported = new ArrayList<>();
            boolean foreign = false;
            LocalDateTime updated = line.getUpdatedDate();
            for (EstimateLineRoomQtyEntity cell : line.getRoomQtys()) {
                if (isImportedCell(cell.getAiMeta())) {
                    imported.add(cell.getRoom().getId());
                    updated = later(updated, cell.getUpdatedDate());
                } else {
                    foreign = true;
                }
            }
            if (!imported.isEmpty()) {
                out.add(new ImportedLine(line.getId(), line.getWorkItem().getId(), List.copyOf(imported), foreign,
                        updated));
            }
        }
        return out;
    }

    /** One delete unit: unassigns every imported cell of the line; the line goes with its last room. */
    private UnitOutcome deleteLine(Long projectId, ImportedLine line) {
        tx.executeWithoutResult(status -> {
            for (Long roomId : line.roomIds()) {
                assignmentService.unassign(projectId, line.workItemId(), roomId);
            }
        });
        return UnitOutcome.SUCCEEDED;
    }

    /** {@code true} for a cell whose marker was written by this section's import. */
    static boolean isImportedCell(CellAiMeta meta) {
        return meta != null && "JOB".equals(meta.origin()) && meta.rationale() != null
                && meta.rationale().startsWith(RATIONALE_CODE + "|");
    }

    private static LocalDateTime later(LocalDateTime a, LocalDateTime b) {
        if (a == null) {
            return b;
        }
        return b != null && b.isAfter(a) ? b : a;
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

    /** The value of a row: the sheet value, else quantity times price, else zero. */
    static BigDecimal valueOf(OfertaLine line) {
        if (line.value() != null) {
            return line.value();
        }
        if (line.qty() != null && line.price() != null) {
            return line.qty().multiply(line.price());
        }
        return BigDecimal.ZERO;
    }

    /** The workbook unit price of a row: the sheet price, else value divided by quantity; {@code null} if unknown. */
    static BigDecimal unitPrice(OfertaLine line) {
        if (line.price() != null) {
            return line.price();
        }
        if (line.value() != null && line.qty() != null && line.qty().signum() > 0) {
            return line.value().divide(line.qty(), 4, RoundingMode.HALF_UP);
        }
        return null;
    }

    /** {@code m2}, {@code m²}, {@code м2} and their variants: an area unit. */
    static boolean isAreaUnit(String unit) {
        if (unit == null) {
            return false;
        }
        String u = unit.toLowerCase(Locale.ROOT).replace("²", "2").replace("^", "").replaceAll("[\\s.]+", "");
        return u.equals("m2") || u.equals("м2");
    }

    /**
     * Places the quantity of a row into rooms. The per-room quantities of the sheet win; a part of the total
     * that has no room column goes to the first written cell. A row without per-room quantities is split by
     * floor area for an area unit (the remainder of the rounding on the last room), otherwise it goes to the
     * first room.
     */
    static Distribution distribute(OfertaLine line, List<RoomRef> rooms, boolean areaUnit, BigDecimal tolerance) {
        BigDecimal total = line.qty();
        Map<String, BigDecimal> byRoom = new LinkedHashMap<>();
        line.roomQty().forEach((name, q) -> {
            if (q != null && q.signum() > 0) {
                byRoom.merge(WorkMatcher.normalizeName(name), q, BigDecimal::add);
            }
        });
        List<CellQty> cells = new ArrayList<>();
        for (RoomRef room : rooms) {
            BigDecimal q = byRoom.get(WorkMatcher.normalizeName(room.label()));
            if (q != null) {
                cells.add(new CellQty(room, q));
            }
        }
        if (!cells.isEmpty()) {
            BigDecimal placed = cells.stream().map(CellQty::quantity).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal rest = total.subtract(placed);
            if (rest.compareTo(tolerance) > 0) {
                CellQty first = cells.get(0);
                cells.set(0, new CellQty(first.room(), first.quantity().add(rest)));
                return new Distribution(List.copyOf(cells), false, false, true);
            }
            return new Distribution(List.copyOf(cells), false, false, false);
        }
        if (areaUnit) {
            List<RoomRef> withArea = rooms.stream()
                    .filter(r -> r.floorArea() != null && r.floorArea().signum() > 0).toList();
            if (!withArea.isEmpty()) {
                List<BigDecimal> weights = withArea.stream().map(RoomRef::floorArea).toList();
                List<BigDecimal> shares = split(total, weights);
                for (int i = 0; i < withArea.size(); i++) {
                    if (shares.get(i).signum() > 0) {
                        cells.add(new CellQty(withArea.get(i), shares.get(i)));
                    }
                }
                if (!cells.isEmpty()) {
                    return new Distribution(List.copyOf(cells), true, false, false);
                }
            }
        }
        return new Distribution(List.of(new CellQty(rooms.get(0), total)), false, true, false);
    }

    /**
     * Splits {@code quantity} in proportion to {@code weights}, each share rounded to 2 places; the rounding
     * remainder goes to the last share so that the shares always add up to the quantity.
     */
    static List<BigDecimal> split(BigDecimal quantity, List<BigDecimal> weights) {
        BigDecimal sum = weights.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        List<BigDecimal> shares = new ArrayList<>();
        BigDecimal given = BigDecimal.ZERO;
        for (int i = 0; i < weights.size(); i++) {
            BigDecimal share;
            if (i == weights.size() - 1) {
                share = quantity.subtract(given);
            } else {
                share = quantity.multiply(weights.get(i)).divide(sum, 2, RoundingMode.HALF_UP);
            }
            shares.add(share);
            given = given.add(share);
        }
        int last = shares.size() - 1;
        if (last > 0 && shares.get(last).signum() < 0) {
            // Rounding pushed the earlier shares over the quantity: take the excess back from the largest one.
            BigDecimal excess = shares.get(last).negate();
            int largest = 0;
            for (int i = 1; i < last; i++) {
                if (shares.get(i).compareTo(shares.get(largest)) > 0) {
                    largest = i;
                }
            }
            shares.set(largest, shares.get(largest).subtract(excess));
            shares.set(last, BigDecimal.ZERO);
        }
        return shares;
    }

    private static EstimateLineEntity lineOf(EstimateEntity estimate, Long workItemId) {
        if (estimate == null || estimate.getLines() == null) {
            return null;
        }
        for (EstimateLineEntity l : estimate.getLines()) {
            if (l.getWorkItem() != null && Objects.equals(l.getWorkItem().getId(), workItemId)) {
                return l;
            }
        }
        return null;
    }
}
