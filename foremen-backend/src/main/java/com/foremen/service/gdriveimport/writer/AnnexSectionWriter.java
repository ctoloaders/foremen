package com.foremen.service.gdriveimport.writer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.controller.model.AddLineRequest;
import com.foremen.dao.EstimateAmendmentDao;
import com.foremen.dao.EstimateDao;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.RoomDao;
import com.foremen.dao.WorkItemDao;
import com.foremen.dao.model.ChangeType;
import com.foremen.dao.model.AmendmentStatus;
import com.foremen.dao.model.EstimateAmendmentEntity;
import com.foremen.dao.model.EstimateEntity;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.EstimateLineEntity;
import com.foremen.dao.model.EstimateLineRoomQtyEntity;
import com.foremen.service.execution.amendment.AmendmentService;
import com.foremen.service.execution.amendment.MergeResolution;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.ImportLifecycleService;
import com.foremen.service.gdriveimport.decision.DecisionCandidates;
import com.foremen.service.gdriveimport.decision.GdriveImportDecisionService;
import com.foremen.service.gdriveimport.decision.ReferenceTotal;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel.Annex;
import com.foremen.service.gdriveimport.parse.ParseModel.AnnexLine;
import com.foremen.service.gdriveimport.parse.ParseModel.DodatkoweData;
import com.foremen.service.gdriveimport.parse.ParseModel.SumaData;
import com.foremen.service.gdriveimport.report.ReportCodes;
import com.foremen.service.gdriveimport.section.DeletePlan;
import com.foremen.service.gdriveimport.section.DeletePlan.KeptRecord;
import com.foremen.service.gdriveimport.section.EditedAfterImportPartitioner;
import com.foremen.service.gdriveimport.section.EditedAfterImportPartitioner.Partition;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionFailedException;
import com.foremen.service.gdriveimport.section.SectionWriter;
import com.foremen.service.gdriveimport.section.UnitOutcome;
import com.foremen.service.gdriveimport.status.ImportProjectStatus;
import com.foremen.service.gdriveimport.status.ImportProjectStatusResolver;
import com.foremen.service.gdriveimport.writer.WorkMatcher.CatalogWork;
import com.foremen.service.gdriveimport.writer.WorkMatcher.Match;
import com.foremen.service.model.AmendmentServiceExtendedModel;

/**
 * FOR-05-04b task 4.5 (Requirements 6.7 to 6.10, 21.1) - the {@code ANNEXES} section, the {@code Dodatkowe}
 * tab. One unit per <em>active</em> annex: its checkbox is {@code TRUE} and it has at least one non-zero line
 * (design D7). In {@link #parse} the other blocks are only reported:
 * <ul>
 *   <li>{@code annexSkippedNotActive}: the checkbox is not {@code TRUE} but the block has an amount (a declared
 *       sum or a non-zero line), for example annex 4 of the first sample ({@code 3788.95}, no lines);</li>
 *   <li>{@code annexEmpty}: the checkbox is {@code TRUE} but there is no non-zero line.</li>
 * </ul>
 * A block without an amount and without a checkbox is a blank template block and is ignored.
 *
 * <p>A unit runs the same domain services as a user would, in one transaction (so a failure leaves no half-built
 * annex): {@link AmendmentService#create} (project {@code ACTIVE}, baseline {@code SIGNED}, one {@code OPEN}
 * amendment), {@link AmendmentService#addLines}, then {@link ImportLifecycleService#markAnnexEffective}, the
 * import-only transition to {@code EFFECTIVE} with the date of the block (no signing document, no client
 * notification; design F2). A block without a date takes the project start date, else today, and is listed as
 * {@code annexWithoutDate}.
 *
 * <p>Lines. The sheet has no rooms for annex lines, so a line is placed against the estimate:
 * <ul>
 *   <li>the line is matched to a catalog work ({@link WorkMatcher}); an unmatched line is skipped and listed as
 *       {@code unmatchedWorks} with its value;</li>
 *   <li>a positive quantity is a volume change in the room where the estimate has the largest quantity of that
 *       work; a work that is not on the estimate is an additional work in the first room
 *       ({@code quantityToFirstRoom});</li>
 *   <li>a negative quantity is a negative volume change, spread over the rooms of the estimate by their
 *       quantity (a change cannot make a room negative); the part that does not fit is listed as unmatched;</li>
 *   <li>the unit price is the workbook price (value divided by quantity), so the amount of the annex is the
 *       amount of the sheet.</li>
 * </ul>
 * After the last unit the checkpoints compare the declared block sum with the sum of its lines
 * ({@code annexSumsMatch}) and the estimate plus the created annexes with {@code Suma}.
 */
@Component
public class AnnexSectionWriter implements SectionWriter<AnnexSectionWriter.Plan> {

    public static final String SHEET = "Dodatkowe";
    public static final String CHECKPOINT_CREATED = "annexesCreated";
    public static final String CHECKPOINT_SUMS = "annexSumsMatch";
    public static final String CHECKPOINT_INACTIVE = "inactiveAnnexesWithAmounts";
    public static final String CHECKPOINT_TOTAL = "estimatePlusAnnexesMatchesSuma";
    public static final String REASON_NOT_IN_CATALOG = "notInCatalog";
    public static final String REASON_NOT_IN_ESTIMATE = "notInEstimate";
    public static final String REASON_EXCEEDS_ESTIMATE = "exceedsEstimate";
    public static final String REASON_NO_PRICE = "noPrice";

    /** Report code of an annex skipped because the project already holds that annex number (Requirement 17.2). */
    public static final String ALREADY_PRESENT = "alreadyPresent";
    public static final String CHECKPOINT_ALREADY_PRESENT = "annexesAlreadyPresent";
    /** {@link KeptRecord} entity type of a kept annex. */
    public static final String ENTITY_TYPE = "ESTIMATE_AMENDMENT";

    private static final int QTY_SCALE = 4;
    private static final BigDecimal QTY_EPSILON = new BigDecimal("0.0001");

    /** An active annex block with its non-zero lines. */
    public record AnnexUnit(Annex annex, List<AnnexLine> lines) {
    }

    /** One amendment line to write: a quantity delta in a room. */
    public record Part(Long roomId, BigDecimal delta, ChangeType type) {
    }

    /**
     * The placement of one annex line.
     *
     * @param parts       the amendment lines to add
     * @param unplaced    the absolute quantity that could not be placed (negative lines only)
     * @param toFirstRoom the work is not on the estimate, so it goes to the first room
     */
    public record Placement(List<Part> parts, BigDecimal unplaced, boolean toFirstRoom) {
    }

    /** The parsed blocks, the project figures and the running totals of the section. */
    public static final class Plan {
        final List<AnnexUnit> units;
        final WorkMatcher matcher;
        /** Room ids in project order, with their labels. */
        final Map<Long, String> rooms;
        /** Work item id to {room id to estimate quantity}, rooms in project order. */
        final Map<Long, Map<Long, BigDecimal>> baseline;
        final BigDecimal sumaNetto;
        final int inactiveBlocks;
        final int inactiveWithAmounts;
        /** Numbers of the annexes skipped because the project already holds them (natural key). */
        final List<Integer> alreadyPresent;
        /** FOR-05-04c (Requirement 28.3): the import project status is {@code DRAFT}; no annex is created. */
        boolean draft;
        int created;
        int sumsMatched;
        BigDecimal createdValue = BigDecimal.ZERO;

        Plan(List<AnnexUnit> units, WorkMatcher matcher, Map<Long, String> rooms,
             Map<Long, Map<Long, BigDecimal>> baseline, BigDecimal sumaNetto, int inactiveBlocks,
             int inactiveWithAmounts) {
            this(units, matcher, rooms, baseline, sumaNetto, inactiveBlocks, inactiveWithAmounts, List.of());
        }

        Plan(List<AnnexUnit> units, WorkMatcher matcher, Map<Long, String> rooms,
             Map<Long, Map<Long, BigDecimal>> baseline, BigDecimal sumaNetto, int inactiveBlocks,
             int inactiveWithAmounts, List<Integer> alreadyPresent) {
            this.alreadyPresent = alreadyPresent;
            this.units = units;
            this.matcher = matcher;
            this.rooms = rooms;
            this.baseline = baseline;
            this.sumaNetto = sumaNetto;
            this.inactiveBlocks = inactiveBlocks;
            this.inactiveWithAmounts = inactiveWithAmounts;
        }

        public List<AnnexUnit> units() {
            return units;
        }

        public List<Integer> alreadyPresent() {
            return alreadyPresent;
        }
    }

    private final AmendmentService amendmentService;
    private final ImportLifecycleService lifecycle;
    private final EstimateDao estimateDao;
    private final RoomDao roomDao;
    private final WorkItemDao workItemDao;
    private final ProjectDao projectDao;
    private final EstimateAmendmentDao amendmentDao;
    private final GdriveImportJobDao jobDao;
    private final GdriveImportProperties properties;
    private final ImportProjectStatusResolver statusResolver;
    private final TransactionTemplate tx;

    @PersistenceContext
    private EntityManager entityManager;

    private final GdriveImportDecisionService decisionService;

    public AnnexSectionWriter(AmendmentService amendmentService, ImportLifecycleService lifecycle,
                              EstimateDao estimateDao, RoomDao roomDao, WorkItemDao workItemDao,
                              ProjectDao projectDao, EstimateAmendmentDao amendmentDao, GdriveImportJobDao jobDao,
                              GdriveImportProperties properties, ImportProjectStatusResolver statusResolver,
                              PlatformTransactionManager transactionManager) {
        this(amendmentService, lifecycle, estimateDao, roomDao, workItemDao, projectDao, amendmentDao, jobDao,
                properties, statusResolver, transactionManager, null);
    }

    @Autowired
    public AnnexSectionWriter(AmendmentService amendmentService, ImportLifecycleService lifecycle,
                              EstimateDao estimateDao, RoomDao roomDao, WorkItemDao workItemDao,
                              ProjectDao projectDao, EstimateAmendmentDao amendmentDao, GdriveImportJobDao jobDao,
                              GdriveImportProperties properties, ImportProjectStatusResolver statusResolver,
                              PlatformTransactionManager transactionManager,
                              GdriveImportDecisionService decisionService) {
        this.decisionService = decisionService;
        this.statusResolver = statusResolver;
        this.amendmentService = amendmentService;
        this.lifecycle = lifecycle;
        this.estimateDao = estimateDao;
        this.roomDao = roomDao;
        this.workItemDao = workItemDao;
        this.projectDao = projectDao;
        this.amendmentDao = amendmentDao;
        this.jobDao = jobDao;
        this.properties = properties;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Override
    public GdriveImportSectionCode code() {
        return GdriveImportSectionCode.ANNEXES;
    }

    @Override
    public Plan parse(SectionContext context) {
        var result = context.parseOwn(ParseGroup.DODATKOWE);
        if (result == null || !result.ok() || result.data() == null) {
            throw new SectionFailedException("error.gdriveImport.parseFailed");
        }
        DodatkoweData data = result.dataAs(DodatkoweData.class);

        // FOR-05-04c (Requirement 17.3): the annexes the project already holds, by annex number. Empty on an
        // initial import and after a delete step, so those modes keep their behaviour.
        NaturalKeyIndexes.Annexes existing = tx.execute(s -> NaturalKeyIndexes.Annexes.load(amendmentDao,
                context.projectId()));
        boolean draft = context.jobId() != null
                && statusResolver.forJob(context.jobId()) == ImportProjectStatus.DRAFT;
        List<Integer> alreadyPresent = new ArrayList<>();
        List<AnnexUnit> units = new ArrayList<>();
        int inactiveBlocks = 0;
        int inactiveWithAmounts = 0;
        for (Annex annex : data.annexes()) {
            List<AnnexLine> nonZero = nonZeroLines(annex);
            int row = firstRow(annex);
            if (Boolean.TRUE.equals(annex.active())) {
                if (draft) {
                    // Requirement 28.3: an annex needs an ACTIVE project with a SIGNED baseline; the data left
                    // behind is listed with its sum
                    Map<String, Object> params = new LinkedHashMap<>();
                    params.put("no", annex.no());
                    params.put("sum", amountOf(annex, nonZero));
                    context.report().entry(ReportCodes.ANNEX_SKIPPED_DRAFT_PROJECT, SHEET, row, params);
                } else if (nonZero.isEmpty()) {
                    context.report().entry(ReportCodes.ANNEX_EMPTY, SHEET, row, Map.of("no", annex.no()));
                } else if (existing.exists(annex)) {
                    alreadyPresent.add(annex.no());
                    reportAlreadyPresent(context, annex, row);
                } else {
                    units.add(new AnnexUnit(annex, nonZero));
                }
                continue;
            }
            inactiveBlocks++;
            BigDecimal amount = amountOf(annex, nonZero);
            if (amount.signum() != 0 || !nonZero.isEmpty()) {
                inactiveWithAmounts++;
                Map<String, Object> params = new LinkedHashMap<>();
                params.put("no", annex.no());
                params.put("sum", amount);
                params.put("amount", amount.abs());
                params.put("lines", nonZero.size());
                context.report().entry(ReportCodes.ANNEX_SKIPPED_NOT_ACTIVE, SHEET, row, params);
            }
        }

        BigDecimal sumaNetto = readSumaNetto(context);
        Map<Long, String> rooms = new LinkedHashMap<>();
        Map<Long, Map<Long, BigDecimal>> baseline = new LinkedHashMap<>();
        List<CatalogWork> catalog = new ArrayList<>();
        tx.executeWithoutResult(status -> {
            roomDao.findByProjectId(context.projectId()).forEach(r -> rooms.put(r.getId(), r.getLabel()));
            EstimateEntity estimate = estimateDao.findByProjectId(context.projectId()).orElse(null);
            if (estimate != null) {
                for (EstimateLineEntity line : estimate.getLines()) {
                    if (line.getWorkItem() == null) {
                        continue;
                    }
                    Map<Long, BigDecimal> byRoom = baseline.computeIfAbsent(line.getWorkItem().getId(),
                            k -> new LinkedHashMap<>());
                    for (EstimateLineRoomQtyEntity q : line.getRoomQtys()) {
                        if (q.getRoom() != null && q.getQuantity() != null && q.getQuantity().signum() > 0) {
                            byRoom.merge(q.getRoom().getId(), q.getQuantity(), BigDecimal::add);
                        }
                    }
                }
            }
            workItemDao.findAll().forEach(w -> {
                if (w.isActive()) {
                    catalog.add(new CatalogWork(w.getId(), w.getCode(), w.getNamePL(), w.getNameRU()));
                }
            });
        });
        // Keep the rooms of a work in project order (the estimate collection has no order of its own).
        baseline.replaceAll((workId, byRoom) -> {
            Map<Long, BigDecimal> ordered = new LinkedHashMap<>();
            rooms.keySet().forEach(roomId -> {
                if (byRoom.containsKey(roomId)) {
                    ordered.put(roomId, byRoom.get(roomId));
                }
            });
            return ordered;
        });
        if (!units.isEmpty() && rooms.isEmpty()) {
            throw new SectionFailedException("error.gdriveImport.noRooms");
        }
        Plan plan = new Plan(List.copyOf(units), new WorkMatcher(catalog), rooms, baseline, sumaNetto,
                inactiveBlocks, inactiveWithAmounts, List.copyOf(alreadyPresent));
        plan.draft = draft;
        return plan;
    }

    @Override
    public int total(Plan parsed) {
        return parsed.units.size();
    }

    @Override
    public UnitOutcome writeUnit(SectionContext context, Plan plan, int index) {
        AnnexUnit unit = plan.units.get(index);
        Annex annex = unit.annex();
        boolean warned = false;

        // 1. Place every line (pure); an unplaceable line is reported and left out.
        List<AddLineRequest> requests = new ArrayList<>();
        BigDecimal createdValue = BigDecimal.ZERO;
        Long firstRoom = plan.rooms.keySet().iterator().next();
        for (AnnexLine line : unit.lines()) {
            int row = line.row() == null ? firstRow(annex) : line.row();
            Optional<Match> match = plan.matcher.match(line.lp(), line.namePl(), line.nameRu());
            if (match.isEmpty()) {
                warned = true;
                unplaced(context, annex, line, row, line.qty().abs(), REASON_NOT_IN_CATALOG);
                continue;
            }
            BigDecimal unitPrice = unitPrice(line);
            if (unitPrice == null || unitPrice.signum() <= 0) {
                warned = true;
                unplaced(context, annex, line, row, line.qty().abs(), REASON_NO_PRICE);
                continue;
            }
            Long workId = match.get().work().id();
            Placement placement = place(line.qty(), plan.baseline.getOrDefault(workId, Map.of()), firstRoom);
            if (placement.unplaced().signum() > 0) {
                warned = true;
                unplaced(context, annex, line, row, placement.unplaced(),
                        plan.baseline.containsKey(workId) && !plan.baseline.get(workId).isEmpty()
                                ? REASON_EXCEEDS_ESTIMATE : REASON_NOT_IN_ESTIMATE);
            }
            if (placement.toFirstRoom() && !placement.parts().isEmpty()) {
                warned = true;
                Map<String, Object> params = new LinkedHashMap<>();
                params.put("lp", line.lp());
                params.put("room", plan.rooms.get(firstRoom));
                params.put("quantity", line.qty());
                context.report().entry(ReportCodes.QUANTITY_TO_FIRST_ROOM, SHEET, row, params);
            }
            for (Part part : placement.parts()) {
                requests.add(new AddLineRequest(part.type(), workId, part.roomId(), null, part.delta(),
                        unitPrice, null, description(annex, line, row), MergeResolution.ADD_TO));
                createdValue = createdValue.add(part.delta().multiply(unitPrice));
            }
        }
        if (requests.isEmpty()) {
            // Nothing could be placed: no empty amendment is created.
            context.report().entry(ReportCodes.ANNEX_EMPTY, SHEET, firstRow(annex), Map.of("no", annex.no()));
            return UnitOutcome.SKIPPED;
        }

        // 2. The date of the annex; a missing one falls back and is reported.
        LocalDate date = annex.date();
        if (date == null) {
            LocalDate start = tx.execute(s -> projectDao.findById(context.projectId())
                    .map(p -> p.getStartDate()).orElse(null));
            date = start != null ? start : LocalDate.now();
            warned = true;
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("no", annex.no());
            params.put("date", date.toString());
            params.put("fallback", start != null ? "projectStart" : "today");
            context.report().entry(ReportCodes.ANNEX_WITHOUT_DATE, SHEET, firstRow(annex), params);
        }

        // 3. Create, add the lines, make it effective: one transaction, so a failure leaves nothing behind.
        final LocalDate effective = date;
        final String note = "Dodatkowe: annex " + annex.no();
        tx.executeWithoutResult(status -> {
            AmendmentServiceExtendedModel created = amendmentService.create(context.projectId(), note);
            amendmentService.addLines(context.projectId(), requests);
            tagCreated(context, created.getId());
            lifecycle.markAnnexEffective(created.getId(), effective);
        });

        plan.created++;
        plan.createdValue = plan.createdValue.add(createdValue);
        if (sumsMatch(annex, unit.lines(), properties.toleranceMoney())) {
            plan.sumsMatched++;
        }
        return warned ? UnitOutcome.WARNED : UnitOutcome.SUCCEEDED;
    }

    @Override
    public List<Checkpoint> checkpoints(SectionContext context, Plan plan) {
        List<Checkpoint> out = new ArrayList<>();
        if (plan.draft) {
            // Requirement 28.6: the checkpoints that only make sense for created annexes
            out.add(new Checkpoint(CHECKPOINT_CREATED, "NOT_APPLICABLE", 0, 0, Map.of()));
            out.add(new Checkpoint(CHECKPOINT_SUMS, "NOT_APPLICABLE", 0, 0, Map.of()));
            out.add(new Checkpoint(CHECKPOINT_INACTIVE, plan.inactiveWithAmounts == 0 ? "PASSED" : "WARNED",
                    plan.inactiveWithAmounts, plan.inactiveBlocks, Map.of("count", plan.inactiveWithAmounts)));
            out.add(new Checkpoint(CHECKPOINT_TOTAL, "NOT_APPLICABLE", 0, 0, Map.of()));
            return out;
        }
        out.add(new Checkpoint(CHECKPOINT_CREATED, plan.created >= plan.units.size() ? "PASSED" : "FAILED",
                plan.created, plan.units.size(), Map.of()));
        out.add(new Checkpoint(CHECKPOINT_SUMS, plan.sumsMatched >= plan.created ? "PASSED" : "WARNED",
                plan.sumsMatched, plan.created, Map.of()));
        out.add(new Checkpoint(CHECKPOINT_INACTIVE, plan.inactiveWithAmounts == 0 ? "PASSED" : "WARNED",
                plan.inactiveWithAmounts, plan.inactiveBlocks, Map.of("count", plan.inactiveWithAmounts)));
        if (!plan.alreadyPresent.isEmpty()) {
            out.add(new Checkpoint(CHECKPOINT_ALREADY_PRESENT, "PASSED", plan.alreadyPresent.size(),
                    plan.alreadyPresent.size(), Map.of("count", plan.alreadyPresent.size())));
        }
        // FOR-05-04c (Requirement 25.5e): the chosen total replaces the Suma figure; nothing is rescaled.
        BigDecimal reference = referenceTotal(context);
        BigDecimal target = reference != null ? reference : plan.sumaNetto;
        if (target != null) {
            BigDecimal estimateTotal = tx.execute(s -> estimateDao.findByProjectId(context.projectId())
                    .map(e -> e.getLines().stream().map(EstimateLineEntity::effectiveValueNet)
                            .reduce(BigDecimal.ZERO, BigDecimal::add))
                    .orElse(BigDecimal.ZERO));
            BigDecimal expected = target.setScale(2, RoundingMode.HALF_UP);
            BigDecimal actual = estimateTotal.add(plan.createdValue).setScale(2, RoundingMode.HALF_UP);
            boolean ok = actual.subtract(expected).abs().compareTo(properties.toleranceMoney()) <= 0;
            Map<String, Object> money = new LinkedHashMap<>();
            money.put("expected", expected);
            money.put("actual", actual);
            money.put("difference", actual.subtract(expected));
            money.put("estimate", estimateTotal.setScale(2, RoundingMode.HALF_UP));
            money.put("annexes", plan.createdValue.setScale(2, RoundingMode.HALF_UP));
            if (reference != null) {
                money.put("referenceTotal", reference.setScale(2, RoundingMode.HALF_UP));
            }
            out.add(new Checkpoint(CHECKPOINT_TOTAL, ok ? "PASSED" : "FAILED", ok ? 1 : 0, 1, money));
        }
        return out;
    }

    // ------------------------------------------------------------------ delete (FOR-05-04c)

    /**
     * Plans the delete step of {@code ANNEXES}: the amendments tagged {@code ANNEXES} are split by
     * {@link EditedAfterImportPartitioner}; an amendment edited after the job that created it finished is kept
     * and listed. One unit deletes one amendment (its lines go with it) through
     * {@link AmendmentService#deleteAmendment}. An annex created by an import is {@code EFFECTIVE}, which that
     * call refuses, so the unit first reopens it (status {@code OPEN}, no effective date) in the same transaction.
     */
    @Override
    public DeletePlan delete(SectionContext context) {
        Partition<EstimateAmendmentEntity> parts = tx.execute(s -> {
            List<EstimateAmendmentEntity> tagged = amendmentDao.findByProjectIdOrderBySeqNoAsc(context.projectId())
                    .stream().filter(a -> code().name().equals(a.getImportSectionCode())).toList();
            Map<Long, LocalDateTime> finished = new HashMap<>();
            for (EstimateAmendmentEntity a : tagged) {
                finished.computeIfAbsent(a.getImportJobId(), id -> jobDao.findById(id)
                        .map(GdriveImportJobEntity::getFinishedAt).orElse(null));
            }
            return EditedAfterImportPartitioner.partition(tagged, EstimateAmendmentEntity::getImportJobId,
                    EstimateAmendmentEntity::getUpdatedDate, finished::get);
        });
        List<Long> ids = parts.toDelete().stream().map(EstimateAmendmentEntity::getId).toList();
        List<KeptRecord> kept = parts.kept().stream()
                .map(a -> KeptRecord.editedAfterImport(ENTITY_TYPE, a.getId())).toList();
        return DeletePlan.of(ids.size(), kept, i -> deleteUnit(ids.get(i)));
    }

    private UnitOutcome deleteUnit(Long amendmentId) {
        Boolean deleted = tx.execute(status -> {
            EstimateAmendmentEntity amendment = amendmentDao.findById(amendmentId).orElse(null);
            if (amendment == null) {
                return false;
            }
            if (amendment.getStatus() != AmendmentStatus.OPEN) {
                amendment.setStatus(AmendmentStatus.OPEN);
                amendment.setEffectiveDate(null);
                amendmentDao.save(amendment);
            }
            amendmentService.deleteAmendment(amendmentId);
            return true;
        });
        return Boolean.TRUE.equals(deleted) ? UnitOutcome.SUCCEEDED : UnitOutcome.SKIPPED;
    }

    // ------------------------------------------------------------------ helpers

    /**
     * Tags the amendment and its lines with the job and {@code ANNEXES} (Requirement 12.1). {@link #tag} sets the
     * write-once pair on the loaded amendment; the columns are {@code updatable = false}, so the values are
     * persisted with an update statement in the same transaction as the create.
     */
    private void tagCreated(SectionContext context, Long amendmentId) {
        EstimateAmendmentEntity amendment = amendmentDao.findById(amendmentId).orElseThrow();
        tag(amendment, context);
        entityManager.createNativeQuery("UPDATE estimate_amendments SET import_job_id = :job, "
                        + "import_section_code = :code WHERE id = :id")
                .setParameter("job", amendment.getImportJobId())
                .setParameter("code", amendment.getImportSectionCode())
                .setParameter("id", amendmentId).executeUpdate();
        entityManager.createNativeQuery("UPDATE amendment_lines SET import_job_id = :job, "
                        + "import_section_code = :code WHERE amendment_id = :id")
                .setParameter("job", amendment.getImportJobId())
                .setParameter("code", amendment.getImportSectionCode())
                .setParameter("id", amendmentId).executeUpdate();
    }

    static void reportAlreadyPresent(SectionContext context, Annex annex, int row) {
        if (ReportCodes.isKnown(ALREADY_PRESENT)) {
            context.report().entry(ALREADY_PRESENT, SHEET, row, Map.of("no", annex.no()));
        }
    }

    /** The total the user chose in the {@code ESTIMATE_TOTAL} decision, or {@code null} when the job has none. */
    private BigDecimal referenceTotal(SectionContext context) {
        if (decisionService == null) {
            return null;
        }
        return decisionService.resolvedFor(context.jobId(), DecisionCandidates.ESTIMATE_TOTAL)
                .map(ReferenceTotal::of).orElse(null);
    }

    private BigDecimal readSumaNetto(SectionContext context) {
        try {
            var suma = context.parse(ParseGroup.SUMA);
            if (suma != null && suma.ok() && suma.data() != null) {
                return suma.dataAs(SumaData.class).netto();
            }
        } catch (RuntimeException e) {
            // Suma is a reference group only; without it the total check is left out.
        }
        return null;
    }

    private static void unplaced(SectionContext context, Annex annex, AnnexLine line, int row, BigDecimal quantity,
                                 String reason) {
        BigDecimal unit = unitPrice(line);
        BigDecimal value = unit == null ? BigDecimal.ZERO : unit.multiply(quantity).setScale(2, RoundingMode.HALF_UP);
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("annex", annex.no());
        params.put("lp", line.lp());
        params.put("name", line.namePl() != null ? line.namePl() : line.nameRu());
        params.put("quantity", line.qty());
        params.put("value", value);
        params.put("reason", reason);
        context.report().entry(ReportCodes.UNMATCHED_WORKS, SHEET, row, params);
    }

    private static String description(Annex annex, AnnexLine line, int row) {
        StringBuilder sb = new StringBuilder("Dodatkowe ").append(annex.no()).append(", row ").append(row)
                .append(", ").append(line.lp());
        if (line.comment() != null && !line.comment().isBlank()) {
            sb.append(": ").append(line.comment().strip());
        }
        return sb.length() > 500 ? sb.substring(0, 500) : sb.toString();
    }

    /** The lines of a block with a non-zero quantity or value. */
    static List<AnnexLine> nonZeroLines(Annex annex) {
        List<AnnexLine> out = new ArrayList<>();
        for (AnnexLine l : annex.lines()) {
            boolean qty = l.qty() != null && l.qty().signum() != 0;
            boolean value = l.value() != null && l.value().signum() != 0;
            if (qty || value) {
                out.add(l);
            }
        }
        return out;
    }

    /** The amount of a block: the declared sum, else the sum of its lines. */
    static BigDecimal amountOf(Annex annex, List<AnnexLine> nonZero) {
        if (annex.declaredSum() != null && annex.declaredSum().signum() != 0) {
            return annex.declaredSum();
        }
        return linesSum(nonZero);
    }

    static BigDecimal linesSum(List<AnnexLine> lines) {
        BigDecimal total = BigDecimal.ZERO;
        for (AnnexLine l : lines) {
            total = total.add(valueOf(l));
        }
        return total;
    }

    /** The sheet value of a line: the value, else quantity times price, else zero. */
    static BigDecimal valueOf(AnnexLine line) {
        if (line.value() != null) {
            return line.value();
        }
        if (line.qty() != null && line.price() != null) {
            return line.qty().multiply(line.price());
        }
        return BigDecimal.ZERO;
    }

    /** The declared sum agrees with the sum of the lines (a block without a declared sum agrees). */
    static boolean sumsMatch(Annex annex, List<AnnexLine> lines, BigDecimal tolerance) {
        if (annex.declaredSum() == null) {
            return true;
        }
        return annex.declaredSum().subtract(linesSum(lines)).abs().compareTo(tolerance) <= 0;
    }

    /**
     * The positive unit price of a line: the sheet price, else the value divided by the quantity. A negative
     * line has a positive price and a negative quantity.
     */
    static BigDecimal unitPrice(AnnexLine line) {
        if (line.price() != null && line.price().signum() != 0) {
            return line.price().abs();
        }
        if (line.value() != null && line.qty() != null && line.qty().signum() != 0) {
            return line.value().divide(line.qty(), 4, RoundingMode.HALF_UP).abs();
        }
        return null;
    }

    private static int firstRow(Annex annex) {
        return annex.lines().stream().map(AnnexLine::row).filter(r -> r != null).findFirst().orElse(1);
    }

    /**
     * Places the quantity of a line against the estimate quantities of its work.
     * A positive quantity goes to the room with the largest estimate quantity of the work as a volume change, or
     * to the first room as an additional work when the work is not on the estimate. A negative quantity is taken
     * from the rooms of the estimate, largest first, never more than a room holds; the rest is {@code unplaced}.
     *
     * @param quantity  the signed quantity of the annex line
     * @param baseline  room id to estimate quantity of this work, rooms in project order (may be empty)
     * @param firstRoom the first room of the project
     */
    static Placement place(BigDecimal quantity, Map<Long, BigDecimal> baseline, Long firstRoom) {
        BigDecimal q = quantity.setScale(QTY_SCALE, RoundingMode.HALF_UP);
        if (q.signum() > 0) {
            Optional<Map.Entry<Long, BigDecimal>> best = baseline.entrySet().stream()
                    .max(Comparator.comparing(Map.Entry::getValue));
            if (best.isPresent()) {
                // max() returns the last of equal maxima; take the first in project order instead
                BigDecimal top = best.get().getValue();
                Long room = baseline.entrySet().stream().filter(e -> e.getValue().compareTo(top) == 0)
                        .map(Map.Entry::getKey).findFirst().orElse(best.get().getKey());
                return new Placement(List.of(new Part(room, q, ChangeType.VOLUME_CHANGE)), BigDecimal.ZERO, false);
            }
            return new Placement(List.of(new Part(firstRoom, q, ChangeType.ADDITIONAL_WORK)), BigDecimal.ZERO, true);
        }
        if (q.signum() == 0) {
            return new Placement(List.of(), BigDecimal.ZERO, false);
        }
        BigDecimal remaining = q.abs();
        List<Map.Entry<Long, BigDecimal>> rooms = new ArrayList<>(baseline.entrySet());
        rooms.sort(Comparator.comparing((Map.Entry<Long, BigDecimal> e) -> e.getValue()).reversed());
        List<Part> parts = new ArrayList<>();
        for (Map.Entry<Long, BigDecimal> room : rooms) {
            if (remaining.compareTo(QTY_EPSILON) < 0) {
                break;
            }
            BigDecimal held = room.getValue().setScale(QTY_SCALE, RoundingMode.DOWN);
            BigDecimal take = remaining.min(held);
            if (take.signum() > 0) {
                parts.add(new Part(room.getKey(), take.negate(), ChangeType.VOLUME_CHANGE));
                remaining = remaining.subtract(take);
            }
        }
        BigDecimal unplaced = remaining.compareTo(QTY_EPSILON) < 0 ? BigDecimal.ZERO : remaining;
        return new Placement(List.copyOf(parts), unplaced, false);
    }
}
