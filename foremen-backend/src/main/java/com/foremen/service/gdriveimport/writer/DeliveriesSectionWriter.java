package com.foremen.service.gdriveimport.writer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.dao.DeliveryCategoryDao;
import com.foremen.dao.FinishingMaterialDao;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.GdriveImportSectionDao;
import com.foremen.dao.MeasurementUnitDao;
import com.foremen.dao.PurchasePositionDao;
import com.foremen.dao.PurchaseRequestDao;
import com.foremen.dao.model.FinishingMaterialEntity;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.GdriveImportMode;
import com.foremen.dao.model.MaterialCategoryEntity;
import com.foremen.dao.model.MaterialEntity;
import com.foremen.dao.model.PositionKind;
import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.PurchasePositionEntity;
import com.foremen.dao.model.PurchaseRequestEntity;
import com.foremen.dao.model.SourcingPath;
import com.foremen.service.ProjectMaterialService;
import com.foremen.service.PurchasePositionService;
import com.foremen.service.PurchaseRequestService;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel;
import com.foremen.service.gdriveimport.parse.ParseModel.DeliveryRow;
import com.foremen.service.gdriveimport.report.ReportCodes;
import com.foremen.service.gdriveimport.section.DeletePlan;
import com.foremen.service.gdriveimport.section.DeletePlan.KeptRecord;
import com.foremen.service.gdriveimport.section.EditedAfterImportPartitioner;
import com.foremen.service.gdriveimport.section.ImportTagged;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionFailedException;
import com.foremen.service.gdriveimport.section.SectionWriter;
import com.foremen.service.gdriveimport.section.UnitOutcome;
import com.foremen.service.model.ProjectMaterialServiceExtendedModel;
import com.foremen.service.model.PurchasePositionServiceExtendedModel;
import com.foremen.service.model.PurchaseRequestServiceExtendedModel;

import jakarta.persistence.EntityManager;

/**
 * FOR-05-04b task 4.11 (Requirement 13) - the {@code DELIVERIES} section: {@code Harmonogram dostaw} becomes
 * purchase requests and purchase positions of the new project.
 *
 * <ul>
 *   <li>Rows with the same order name ({@code Zamówienie N} or the number {@code N}) form one purchase
 *       request; the delivery date, else the order date, is its expected delivery date, the first link of the
 *       order is its reference link (R13.2). Rows without an order name get no request.</li>
 *   <li>Every row is one position (R13.3): the product and model become a project material (the position has
 *       no name of its own), the quantity is the number read from the cell (the rest, such as {@code +zapas},
 *       goes to the note; no number leaves 1 and reports {@code deliveryQuantityUnparsed}), the net purchase
 *       price is the sheet net price or the 23 % gross price taken back to net, the sale price is the 8 % gross
 *       price taken back to net. Zero or negative prices are dropped. The shop link is kept as given in the
 *       material link; a link longer than the column is kept in the note (R13.5).</li>
 *   <li>The stage comes from {@link DeliveryStatusMap} (R13.4); an unknown text is planned and reported as
 *       {@code deliveryStatusUnknown}.</li>
 *   <li>Nothing is received into stock (R13.6): no goods receipt, shipment, shipment line or stock movement is
 *       created, and no status event is published; a delivered position only carries the stage and the
 *       ordered and accepted quantities.</li>
 * </ul>
 *
 * <p>All writes go through {@link PurchaseRequestService}, {@link ProjectMaterialService} and
 * {@link PurchasePositionService} (which check the import lock) inside the import's bypass scope. A row is one
 * unit and one transaction; the request of its order is created with its first row and reused afterwards.
 */
@Component
public class DeliveriesSectionWriter implements SectionWriter<DeliveriesSectionWriter.Plan> {

    public static final String SHEET = "Harmonogram dostaw";
    public static final String CHECKPOINT_POSITIONS = "positionsCreated";
    public static final String CHECKPOINT_REQUESTS = "requestsCreated";
    public static final String CHECKPOINT_STATUSES = "statusesRecognized";
    public static final String CHECKPOINT_QUANTITIES = "quantitiesParsed";
    /** FOR-05-04d 4.2: positions created from the planned materials, of those not already present. */
    public static final String CHECKPOINT_PLANNED_POSITIONS = "plannedPositionsCreated";

    /** Report code of a row skipped because the natural key already exists (Requirement 17.2). */
    public static final String ALREADY_PRESENT = "alreadyPresent";
    /** Entity types of kept records in the delete report. */
    public static final String ENTITY_POSITION = "PURCHASE_POSITION";
    public static final String ENTITY_REQUEST = "PURCHASE_REQUEST";
    public static final String ENTITY_MATERIAL = "PROJECT_MATERIAL";

    /** Code of the placeholder catalogue entries that the imported materials hang on. */
    public static final String IMPORT_CATEGORY_CODE = "imported";
    public static final String IMPORT_MATERIAL_CODE = "imported_item";
    static final String DEFAULT_UNIT_CODE = "szt";

    private static final BigDecimal VAT_PURCHASE = new BigDecimal("1.23");
    private static final BigDecimal VAT_SALE = new BigDecimal("1.08");
    static final int MAX_MODEL = 255;
    private static final int MAX_LINK = 1024;
    private static final int MAX_REQUEST_LINK = 1000;
    static final int MAX_REFERENCE = 100;
    private static final int MAX_NOTES = 2000;
    private static final Pattern DIGITS = Pattern.compile("(\\d+)(?!.*\\d)");
    private static final DateTimeFormatter DOTTED = DateTimeFormatter.ofPattern("d.M.yyyy");

    /** One row to write. */
    public record Item(DeliveryRow row, String orderKey, DeliveryStatusMap.Mapped status, BigDecimal quantity,
                       boolean quantityParsed) {
    }

    /** What the first rows of an order say about its request. */
    public record OrderMeta(String reference, String link, LocalDate expectedDate, Long categoryId) {
    }

    /** Progress counters of the checkpoints, filled while the units are written. */
    public static final class Stats {
        final AtomicInteger positions = new AtomicInteger();
        final AtomicInteger requests = new AtomicInteger();
        /** FOR-05-04d 4.2: positions created from the planned materials. */
        final AtomicInteger plannedPositions = new AtomicInteger();
    }

    /**
     * @param items          the rows to write, in sheet order
     * @param orders         request data by order key (insertion order = first appearance)
     * @param requestIds     request id by order key, filled as the requests are created
     * @param categories     delivery category id by normalized code or name
     * @param importCategory placeholder material category id
     * @param importMaterial placeholder base material id
     * @param stats          counters of created records
     * @param existing       FOR-05-04c (Requirement 17.3): positions the project already holds, by (order reference,
     *                       product/model); {@code null} unless the section's mode is {@code IMPORT_AND_ADD}
     * @param alreadyPresent rows skipped because their natural key already exists
     */
    public record Plan(List<Item> items, Map<String, OrderMeta> orders, Map<String, Long> requestIds,
                       Map<String, Long> categories, Long importCategory, Long importMaterial, Stats stats,
                       NaturalKeyIndex<DeliveryRow> existing, AtomicInteger alreadyPresent,
                       DeliveryLinkImports links, List<PlannedPositionPlanner.Planned> planned,
                       NaturalKeyIndex<PlannedPositionPlanner.Key> plannedExisting) {

        /** A plan without background link imports and without planned materials. */
        public Plan(List<Item> items, Map<String, OrderMeta> orders, Map<String, Long> requestIds,
                    Map<String, Long> categories, Long importCategory, Long importMaterial, Stats stats,
                    NaturalKeyIndex<DeliveryRow> existing, AtomicInteger alreadyPresent) {
            this(items, orders, requestIds, categories, importCategory, importMaterial, stats, existing,
                    alreadyPresent, null, List.of(), null);
        }

        /** A plan with background link imports and without planned materials. */
        public Plan(List<Item> items, Map<String, OrderMeta> orders, Map<String, Long> requestIds,
                    Map<String, Long> categories, Long importCategory, Long importMaterial, Stats stats,
                    NaturalKeyIndex<DeliveryRow> existing, AtomicInteger alreadyPresent, DeliveryLinkImports links) {
            this(items, orders, requestIds, categories, importCategory, importMaterial, stats, existing,
                    alreadyPresent, links, List.of(), null);
        }

        /** The rows that are written: all of them, less those whose natural key already exists. */
        List<Item> written() {
            return existing == null ? items : items.stream().filter(i -> !existing.exists(i.row())).toList();
        }
    }

    private final PurchaseRequestService requestService;
    private final PurchasePositionService positionService;
    private final ProjectMaterialService materialService;
    private final MeasurementUnitDao unitDao;
    private final DeliveryCategoryDao deliveryCategoryDao;
    private final EntityManager entityManager;
    private final PurchaseRequestDao requestDao;
    private final PurchasePositionDao positionDao;
    private final FinishingMaterialDao materialDao;
    private final GdriveImportJobDao jobDao;
    private final GdriveImportSectionDao sectionDao;
    private final TransactionTemplate tx;
    private final ProductLinkImporter linkImporter;
    private final boolean aiStub;

    public DeliveriesSectionWriter(PurchaseRequestService requestService, PurchasePositionService positionService,
                                   ProjectMaterialService materialService, MeasurementUnitDao unitDao,
                                   DeliveryCategoryDao deliveryCategoryDao, EntityManager entityManager,
                                   PurchaseRequestDao requestDao, PurchasePositionDao positionDao,
                                   FinishingMaterialDao materialDao, GdriveImportJobDao jobDao,
                                   GdriveImportSectionDao sectionDao, PlatformTransactionManager transactionManager) {
        this(requestService, positionService, materialService, unitDao, deliveryCategoryDao, entityManager,
                requestDao, positionDao, materialDao, jobDao, sectionDao, transactionManager, null, true);
    }

    @Autowired
    public DeliveriesSectionWriter(PurchaseRequestService requestService, PurchasePositionService positionService,
                                   ProjectMaterialService materialService, MeasurementUnitDao unitDao,
                                   DeliveryCategoryDao deliveryCategoryDao, EntityManager entityManager,
                                   PurchaseRequestDao requestDao, PurchasePositionDao positionDao,
                                   FinishingMaterialDao materialDao, GdriveImportJobDao jobDao,
                                   GdriveImportSectionDao sectionDao, PlatformTransactionManager transactionManager,
                                   ProductLinkImporter linkImporter, GdriveImportProperties props) {
        this(requestService, positionService, materialService, unitDao, deliveryCategoryDao, entityManager,
                requestDao, positionDao, materialDao, jobDao, sectionDao, transactionManager, linkImporter,
                props.aiStub() || props.driveStub());
    }

    DeliveriesSectionWriter(PurchaseRequestService requestService, PurchasePositionService positionService,
                            ProjectMaterialService materialService, MeasurementUnitDao unitDao,
                            DeliveryCategoryDao deliveryCategoryDao, EntityManager entityManager,
                            PurchaseRequestDao requestDao, PurchasePositionDao positionDao,
                            FinishingMaterialDao materialDao, GdriveImportJobDao jobDao,
                            GdriveImportSectionDao sectionDao, PlatformTransactionManager transactionManager,
                            ProductLinkImporter linkImporter, boolean aiStub) {
        this.linkImporter = linkImporter;
        this.aiStub = aiStub;
        this.requestService = requestService;
        this.positionService = positionService;
        this.materialService = materialService;
        this.unitDao = unitDao;
        this.deliveryCategoryDao = deliveryCategoryDao;
        this.entityManager = entityManager;
        this.requestDao = requestDao;
        this.positionDao = positionDao;
        this.materialDao = materialDao;
        this.jobDao = jobDao;
        this.sectionDao = sectionDao;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Override
    public GdriveImportSectionCode code() {
        return GdriveImportSectionCode.DELIVERIES;
    }

    // ------------------------------------------------------------------ parse

    @Override
    public Plan parse(SectionContext context) {
        var result = context.parseOwn(ParseGroup.DOSTAW);
        if (result == null || !result.ok() || result.data() == null) {
            throw new SectionFailedException("error.gdriveImport.parseFailed");
        }
        ParseModel.DostawData data = result.dataAs(ParseModel.DostawData.class);
        Map<String, Long> categories = categoryIndex();

        List<Item> items = new ArrayList<>();
        Map<String, OrderMeta> orders = new LinkedHashMap<>();
        for (DeliveryRow row : data.rows()) {
            if (isBlank(row.product()) && isBlank(row.model())) {
                continue;
            }
            int rowNo = row.row() == null ? 0 : row.row();
            DeliveryStatusMap.Mapped status = DeliveryStatusMap.map(row.status());
            if (!status.recognized()) {
                context.report().entry(ReportCodes.DELIVERY_STATUS_UNKNOWN, SHEET, rowNo,
                        Map.of("status", row.status()));
            }
            boolean parsed = row.qty() != null && row.qty().signum() > 0;
            if (!parsed) {
                Map<String, Object> params = new LinkedHashMap<>();
                params.put("qtyRaw", row.qtyRaw());
                context.report().entry(ReportCodes.DELIVERY_QUANTITY_UNPARSED, SHEET, rowNo, params);
            }
            BigDecimal quantity = parsed ? row.qty().setScale(3, RoundingMode.HALF_UP) : BigDecimal.ONE;
            String key = orderKey(row.orderRef());
            if (key != null) {
                orders.merge(key, meta(row, categories), DeliveriesSectionWriter::mergeMeta);
            }
            items.add(new Item(row, key, status, quantity, parsed));
        }
        Long category = null;
        Long material = null;
        if (!items.isEmpty()) {
            Long[] ids = tx.execute(s -> importCatalogue());
            category = ids[0];
            material = ids[1];
        }
        NaturalKeyIndex<DeliveryRow> existing = null;
        if (effectiveMode(context) == GdriveImportMode.IMPORT_AND_ADD) {
            existing = tx.execute(status ->
                    NaturalKeyIndexes.Deliveries.load(requestDao, positionDao, context.projectId()));
        }
        List<PlannedPositionPlanner.Planned> planned = List.of();
        NaturalKeyIndex<PlannedPositionPlanner.Key> plannedExisting = null;
        if (!data.plannedMaterials().isEmpty()) {
            planned = tx.execute(status -> PlannedPositionPlanner.planAll(data.plannedMaterials(),
                    loadRooms(context.projectId()), loadTypes(), loadSlots(context.projectId())));
            if (effectiveMode(context) == GdriveImportMode.IMPORT_AND_ADD) {
                plannedExisting = tx.execute(status ->
                        NaturalKeyIndexes.PlannedPositions.load(positionDao, context.projectId()));
            }
        }
        return new Plan(List.copyOf(items), orders, new ConcurrentHashMap<>(), categories, category, material,
                new Stats(), existing, new AtomicInteger(), new DeliveryLinkImports(linkImporter, aiStub,
                        DeliveryLinkImports.DEFAULT_THREADS, DeliveryLinkImports.DEFAULT_TIMEOUT),
                List.copyOf(planned), plannedExisting);
    }

    // ------------------------------------------------------------------ planned materials (FOR-05-04d 4.2)

    private List<PlannedPositionPlanner.RoomRef> loadRooms(Long projectId) {
        return entityManager.createQuery("select r.id, r.label from RoomEntity r where r.project.id = :pid "
                + "order by r.sortOrder, r.id", Object[].class).setParameter("pid", projectId).getResultList()
                .stream().map(r -> new PlannedPositionPlanner.RoomRef((Long) r[0], (String) r[1])).toList();
    }

    private List<PlannedPositionPlanner.TypeRef> loadTypes() {
        return entityManager.createQuery("select t.id, t.code, t.nameRU, t.namePL from MaterialTypeEntity t "
                + "where t.active = true order by t.id", Object[].class).getResultList().stream()
                .map(t -> new PlannedPositionPlanner.TypeRef((Long) t[0], (String) t[1], (String) t[2], (String) t[3]))
                .toList();
    }

    /**
     * The finishing material lines of the project's estimate with the room of their cell, their type and the
     * active work category of their work. The lines are seeded from the work-material-consumption norms
     * ({@code work_material_consumptions}, finishing branch) when a work is assigned to a room, so a line with
     * a type in a room says "the work of this line consumes this type here".
     */
    private List<PlannedPositionPlanner.Slot> loadSlots(Long projectId) {
        return entityManager.createQuery("select m.id, rm.id, ft.id, wc.id, wc.active "
                + "from EstimateLineRoomMaterialEntity m join m.roomQty q join q.room rm join q.line l "
                + "join l.estimate e join m.finishingType ft left join l.workItem wi left join wi.workCategory wc "
                + "where e.project.id = :pid and m.branch = :branch order by m.id", Object[].class)
                .setParameter("pid", projectId)
                .setParameter("branch", com.foremen.dao.model.ConsumptionBranch.finishing).getResultList().stream()
                .map(s -> new PlannedPositionPlanner.Slot((Long) s[0], (Long) s[1], (Long) s[2],
                        s[3] != null && Boolean.TRUE.equals(s[4]) ? (Long) s[3] : null))
                .toList();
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

    // ------------------------------------------------------------------ delete

    /** A tagged record as the delete planner sees it; the links tell which kept positions hold a request/material. */
    record TaggedRow(Long id, Long jobId, LocalDateTime updated, Long requestId, Long materialId) {
    }

    /** One delete unit: the entity type and the record id. */
    record DeleteUnit(String entityType, Long id) {
    }

    /**
     * FOR-05-04c (Requirements 12.1, 13.2, 16.1): the tagged positions, requests and project materials of the
     * section are split by {@link EditedAfterImportPartitioner}. Positions go first (a request delete would
     * otherwise unlink them, a material delete is refused while a position uses it), then requests, then
     * materials. A request or material still held by a kept position is kept too.
     */
    @Override
    public DeletePlan delete(SectionContext context) {
        Map<Long, LocalDateTime> finished = new HashMap<>();
        Function<Long, LocalDateTime> finishedAt = jobId -> finished.computeIfAbsent(jobId,
                id -> jobDao.findById(id).map(GdriveImportJobEntity::getFinishedAt).orElse(null));
        String section = code().name();
        Long projectId = context.projectId();
        List<List<TaggedRow>> rows = tx.execute(status -> {
            List<TaggedRow> positions = positionDao.findAll((root, query, cb) -> cb.and(
                    cb.equal(root.get("project").get("id"), projectId),
                    cb.equal(root.get("importSectionCode"), section),
                    cb.isNotNull(root.get("importJobId")))).stream()
                    .map(p -> new TaggedRow(p.getId(), p.getImportJobId(), p.getUpdatedDate(),
                            p.getPurchaseRequest() == null ? null : p.getPurchaseRequest().getId(),
                            p.getPlannedMaterial() == null ? null : p.getPlannedMaterial().getId()))
                    .toList();
            List<TaggedRow> requests = requestDao.findAll((root, query, cb) -> cb.and(
                    cb.equal(root.get("project").get("id"), projectId),
                    cb.equal(root.get("importSectionCode"), section),
                    cb.isNotNull(root.get("importJobId")))).stream()
                    .map(r -> new TaggedRow(r.getId(), r.getImportJobId(), r.getUpdatedDate(), null, null))
                    .toList();
            List<TaggedRow> materials = materialDao.findAll((root, query, cb) -> cb.and(
                    cb.equal(root.get("project").get("id"), projectId),
                    cb.equal(root.get("importSectionCode"), section),
                    cb.isNotNull(root.get("importJobId")))).stream()
                    .map(m -> new TaggedRow(m.getId(), m.getImportJobId(), m.getUpdatedDate(), null, null))
                    .toList();
            return List.of(positions, requests, materials);
        });
        return planDelete(rows.get(0), rows.get(1), rows.get(2), finishedAt, this::deleteUnit);
    }

    /** Pure planning of the delete step; {@code deleter} runs one unit. */
    static DeletePlan planDelete(List<TaggedRow> positions, List<TaggedRow> requests, List<TaggedRow> materials,
                                 Function<Long, LocalDateTime> finishedAt,
                                 Function<DeleteUnit, UnitOutcome> deleter) {
        var p = EditedAfterImportPartitioner.partition(positions, TaggedRow::jobId, TaggedRow::updated, finishedAt);
        Set<Long> heldRequests = new HashSet<>();
        Set<Long> heldMaterials = new HashSet<>();
        p.kept().forEach(k -> {
            if (k.requestId() != null) {
                heldRequests.add(k.requestId());
            }
            if (k.materialId() != null) {
                heldMaterials.add(k.materialId());
            }
        });
        var r = EditedAfterImportPartitioner.partition(requests, TaggedRow::jobId, TaggedRow::updated, finishedAt);
        var m = EditedAfterImportPartitioner.partition(materials, TaggedRow::jobId, TaggedRow::updated, finishedAt);

        List<DeleteUnit> units = new ArrayList<>();
        List<KeptRecord> kept = new ArrayList<>();
        p.toDelete().forEach(x -> units.add(new DeleteUnit(ENTITY_POSITION, x.id())));
        p.kept().forEach(x -> kept.add(KeptRecord.editedAfterImport(ENTITY_POSITION, x.id())));
        r.toDelete().forEach(x -> {
            if (heldRequests.contains(x.id())) {
                kept.add(KeptRecord.editedAfterImport(ENTITY_REQUEST, x.id()));
            } else {
                units.add(new DeleteUnit(ENTITY_REQUEST, x.id()));
            }
        });
        r.kept().forEach(x -> kept.add(KeptRecord.editedAfterImport(ENTITY_REQUEST, x.id())));
        m.toDelete().forEach(x -> {
            if (heldMaterials.contains(x.id())) {
                kept.add(KeptRecord.editedAfterImport(ENTITY_MATERIAL, x.id()));
            } else {
                units.add(new DeleteUnit(ENTITY_MATERIAL, x.id()));
            }
        });
        m.kept().forEach(x -> kept.add(KeptRecord.editedAfterImport(ENTITY_MATERIAL, x.id())));
        return DeletePlan.of(units.size(), kept, i -> deleter.apply(units.get(i)));
    }

    /**
     * Deletes one unit in its own transaction through the existing service delete path. The service refuses a
     * position beyond {@code PLANNED}/{@code CANCELLED}; a position the import moved to a later stage and that
     * nobody edited since is first put back to {@code PLANNED} by {@code applyImportedState} (import-only, no
     * event, no stock effect), then deleted.
     */
    private UnitOutcome deleteUnit(DeleteUnit unit) {
        tx.executeWithoutResult(status -> {
            switch (unit.entityType()) {
                case ENTITY_POSITION -> {
                    PurchasePositionEntity position = positionDao.findById(unit.id()).orElse(null);
                    if (position == null) {
                        return;
                    }
                    if (position.getStatus() != PositionStatus.PLANNED
                            && position.getStatus() != PositionStatus.CANCELLED) {
                        positionService.applyImportedState(unit.id(), null, PositionStatus.PLANNED,
                                BigDecimal.ZERO, BigDecimal.ZERO);
                    }
                    positionService.deleteById(unit.id());
                }
                case ENTITY_REQUEST -> requestService.deleteById(unit.id());
                default -> materialService.deleteById(unit.id());
            }
        });
        return UnitOutcome.SUCCEEDED;
    }

    @Override
    public int total(Plan parsed) {
        return parsed.items().size() + parsed.planned().size();
    }

    // ------------------------------------------------------------------ write

    @Override
    public UnitOutcome writeUnit(SectionContext context, Plan plan, int index) {
        if (index >= plan.items().size()) {
            return writePlanned(context, plan, plan.planned().get(index - plan.items().size()));
        }
        Item item = plan.items().get(index);
        DeliveryRow row = item.row();
        if (plan.existing() != null && plan.existing().exists(row)) {
            plan.alreadyPresent().incrementAndGet();
            if (ReportCodes.isKnown(ALREADY_PRESENT)) {
                Map<String, Object> params = new LinkedHashMap<>();
                params.put("order", row.orderRef());
                params.put("name", materialName(row));
                context.report().entry(ALREADY_PRESENT, SHEET, row.row() == null ? 0 : row.row(), params);
            }
            return UnitOutcome.SKIPPED;
        }
        Long projectId = context.projectId();
        if (!linkStored(row)) {
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("name", materialName(row));
            params.put("length", row.link().trim().length());
            context.report().entry(ReportCodes.DELIVERY_LINK_NOT_STORED, SHEET, row.row() == null ? 0 : row.row(),
                    params);
        }
        boolean[] requestCreated = {false};
        Long[] requestIdHolder = {null};
        Long[] materialIdHolder = {null};

        tx.executeWithoutResult(status -> {
            Long requestId = item.orderKey() == null ? null : plan.requestIds().get(item.orderKey());
            if (item.orderKey() != null && requestId == null) {
                requestId = createRequest(context, projectId, plan.orders().get(item.orderKey()));
                requestCreated[0] = true;
            }
            requestIdHolder[0] = requestId;

            Long materialId = createMaterial(context, projectId, plan, row);
            materialIdHolder[0] = materialId;
            Long positionId = createPosition(context, projectId, plan, item, materialId);
            var request = requestId == null ? null : requestService.getDao().findById(requestId).orElseThrow();
            boolean ordered = item.status().status() == PositionStatus.ORDERED;
            boolean received = item.status().status() == PositionStatus.RECEIVED;
            positionService.applyImportedState(positionId, request, item.status().status(),
                    ordered || received ? item.quantity() : BigDecimal.ZERO,
                    received ? item.quantity() : BigDecimal.ZERO);
        });

        // committed: remember the request of the order and count
        if (requestCreated[0]) {
            plan.requestIds().put(item.orderKey(), requestIdHolder[0]);
            plan.stats().requests.incrementAndGet();
        }
        plan.stats().positions.incrementAndGet();
        // FOR-05-04d 3.2: the product page of the link fills producer and picture in the background; never fails the row
        if (plan.links() != null && materialLink(row) != null) {
            plan.links().submit(context, new DeliveryLinkImports.Task(materialIdHolder[0], materialLink(row),
                    materialName(row), row.row() == null ? 0 : row.row()));
        }
        return item.status().recognized() && item.quantityParsed() ? UnitOutcome.SUCCEEDED : UnitOutcome.WARNED;
    }

    /**
     * FOR-05-04d 4.2: one planned material (room and material type, no product) becomes a position in the stage
     * the approval workflow starts from: {@code AGREED}, {@code PLANNED}, no planned material, hanging on the
     * finishing estimate line of the room that names the type (FOR-11-07b slot). That is exactly what
     * {@code PurchasePositionService.create} accepts for a position without a product, and what the staff
     * approval list and "send for approval" select ({@code ApprovalStageGuard}: SEND needs AGREED and PLANNED).
     * The work link is stored only when the work is unique; otherwise the planner's automatic link stays.
     */
    private UnitOutcome writePlanned(SectionContext context, Plan plan, PlannedPositionPlanner.Planned planned) {
        var row = planned.row();
        int rowNo = planned.rowNo();
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("room", row.room());
        params.put("type", trimToNull(row.materialType()) != null ? row.materialType() : row.category());
        switch (planned.status()) {
            case ROOM_UNRESOLVED -> {
                context.report().entry(ReportCodes.PLANNED_MATERIAL_ROOM_UNRESOLVED, SHEET, rowNo, params);
                return UnitOutcome.WARNED;
            }
            case TYPE_UNRESOLVED -> {
                context.report().entry(ReportCodes.PLANNED_MATERIAL_TYPE_UNRESOLVED, SHEET, rowNo, params);
                return UnitOutcome.WARNED;
            }
            case NO_SLOT -> {
                params.put("reason", "noEstimateLine");
                context.report().entry(ReportCodes.PLANNED_MATERIAL_WORK_UNRESOLVED, SHEET, rowNo, params);
                return UnitOutcome.WARNED;
            }
            default -> {
                // READY or DUPLICATE: the same room and type already hold a position, in the sheet or the project
                if (isAlreadyPresent(plan, planned)) {
                    plan.alreadyPresent().incrementAndGet();
                    if (ReportCodes.isKnown(ALREADY_PRESENT)) {
                        Map<String, Object> present = new LinkedHashMap<>();
                        present.put("name", params.get("type") + " / " + params.get("room"));
                        context.report().entry(ALREADY_PRESENT, SHEET, rowNo, present);
                    }
                    return UnitOutcome.SKIPPED;
                }
            }
        }
        tx.executeWithoutResult(status -> createPlannedPosition(context, context.projectId(), plan, planned));
        plan.stats().plannedPositions.incrementAndGet();
        if (planned.work() == PlannedPositionPlanner.Work.AMBIGUOUS) {
            params.put("reason", "ambiguous");
            params.put("candidates", planned.candidates());
            context.report().entry(ReportCodes.PLANNED_MATERIAL_WORK_UNRESOLVED, SHEET, rowNo, params);
            return UnitOutcome.WARNED;
        }
        return UnitOutcome.SUCCEEDED;
    }

    /** The same room and type already hold a position: earlier in the sheet, or (add mode) in the project. */
    private static boolean isAlreadyPresent(Plan plan, PlannedPositionPlanner.Planned planned) {
        return planned.status() == PlannedPositionPlanner.Status.DUPLICATE
                || planned.status() == PlannedPositionPlanner.Status.READY && plan.plannedExisting() != null
                && plan.plannedExisting().exists(planned.key());
    }

    private Long createPlannedPosition(SectionContext context, Long projectId, Plan plan,
                                       PlannedPositionPlanner.Planned planned) {
        var row = planned.row();
        PurchasePositionServiceExtendedModel model = new PurchasePositionServiceExtendedModel();
        model.setProjectId(projectId);
        model.setKind(PositionKind.FINISHING);
        model.setSourcingPath(SourcingPath.AGREED);
        model.setEstimateReferenceId(planned.bomId());
        model.setWorkCategoryId(planned.workCategoryId());
        model.setQuantity(row.quantity() != null && row.quantity().signum() > 0
                ? row.quantity().setScale(3, RoundingMode.HALF_UP) : BigDecimal.ONE);
        model.setUnitId(unitId(row.unit()));
        String category = fold(row.category());
        model.setDeliveryCategoryId(category.isEmpty() ? null : plan.categories().get(category));
        model.setNotes(plannedNotes(row));
        Long id = positionService.create(model).getId();
        tagCreated(PurchasePositionEntity.class, "purchase_positions", id, context);
        return id;
    }

    /** The room and the sheet's comment and link of a planned material; the position has no material to keep them. */
    static String plannedNotes(com.foremen.service.gdriveimport.parse.ParseModel.PlannedMaterialRow row) {
        List<String> parts = new ArrayList<>();
        add(parts, "Lokalizacja", row.room());
        add(parts, null, row.comment());
        String link = trimToNull(row.link());
        if (link != null) {
            parts.add(LINK_LABEL + link);
        }
        String joined = String.join("; ", parts);
        return joined.isEmpty() ? null : cut(joined, MAX_NOTES);
    }

    private Long createRequest(SectionContext context, Long projectId, OrderMeta meta) {
        PurchaseRequestServiceExtendedModel model = new PurchaseRequestServiceExtendedModel();
        model.setProjectId(projectId);
        model.setReferenceNumber(cut(meta.reference(), MAX_REFERENCE));
        if (meta.link() != null && meta.link().length() <= MAX_REQUEST_LINK) {
            model.setReferenceLink(meta.link());
        }
        model.setExpectedDeliveryDate(meta.expectedDate());
        model.setDeliveryCategoryId(meta.categoryId());
        Long id = requestService.create(model).getId();
        tagCreated(PurchaseRequestEntity.class, "purchase_requests", id, context);
        return id;
    }

    private Long createMaterial(SectionContext context, Long projectId, Plan plan, DeliveryRow row) {
        ProjectMaterialServiceExtendedModel model = new ProjectMaterialServiceExtendedModel();
        model.setProjectId(projectId);
        model.setCategoryId(plan.importCategory());
        model.setMaterialId(plan.importMaterial());
        model.setUnitId(unitId(row.qtyNote()));
        model.setModel(cut(materialName(row), MAX_MODEL));
        model.setLink(materialLink(row));
        BigDecimal net = purchaseNet(row);
        model.setPurchasePrice(net);
        model.setRetailNet(net);
        model.setRetailGross(positive(row.grossPrice23()));
        model.setCostNet(net == null ? BigDecimal.ZERO : net);
        Long id = materialService.create(model).getId();
        tagCreated(FinishingMaterialEntity.class, "finishing_materials", id, context);
        return id;
    }

    private Long createPosition(SectionContext context, Long projectId, Plan plan, Item item, Long materialId) {
        DeliveryRow row = item.row();
        PurchasePositionServiceExtendedModel model = new PurchasePositionServiceExtendedModel();
        model.setProjectId(projectId);
        model.setKind(PositionKind.FINISHING);
        model.setSourcingPath(SourcingPath.AGREED);
        model.setPlannedMaterialId(materialId);
        model.setQuantity(item.quantity());
        model.setUnitId(unitId(row.qtyNote()));
        model.setPlannedPurchasePrice(purchaseNet(row));
        model.setSalePrice(saleNet(row));
        model.setDeliveryCategoryId(categoryOf(plan.categories(), row));
        model.setNotes(notes(row));
        Long id = positionService.create(model).getId();
        tagCreated(PurchasePositionEntity.class, "purchase_positions", id, context);
        return id;
    }

    /**
     * Tags a record a service has just inserted (FOR-05-04c, Requirement 12.2). The provenance columns are
     * {@code updatable = false} and the service already inserted the row, so the tag set on the entity is
     * written with one targeted update in the same transaction. {@code table} is a constant of this class.
     */
    private <T extends ImportTagged> void tagCreated(Class<T> type, String table, Long id, SectionContext context) {
        T entity = entityManager.find(type, id);
        tag(entity, context);
        entityManager.createNativeQuery("UPDATE " + table
                + " SET import_job_id = :jobId, import_section_code = :code WHERE id = :id")
                .setParameter("jobId", entity.getImportJobId())
                .setParameter("code", entity.getImportSectionCode())
                .setParameter("id", id).executeUpdate();
    }

    // ------------------------------------------------------------------ checkpoints

    @Override
    public List<Checkpoint> checkpoints(SectionContext context, Plan plan) {
        if (plan.links() != null) {
            plan.links().drain(context); // FOR-05-04d 3.2: wait for the link imports, stops them on cancel
        }
        List<Item> written = plan.written();
        int rows = written.size();
        int created = plan.stats().positions.get();
        int orders = (int) written.stream().map(Item::orderKey).filter(Objects::nonNull).distinct().count();
        int requests = plan.stats().requests.get();
        int withStatus = (int) written.stream().filter(i -> !DeliveryStatusMap.isBlank(i.row().status())).count();
        int recognized = (int) written.stream()
                .filter(i -> !DeliveryStatusMap.isBlank(i.row().status()) && i.status().recognized()).count();
        int parsed = (int) written.stream().filter(Item::quantityParsed).count();
        List<Checkpoint> out = new ArrayList<>();
        out.add(checkpoint(CHECKPOINT_POSITIONS, created, rows));
        out.add(checkpoint(CHECKPOINT_REQUESTS, requests, orders));
        out.add(checkpoint(CHECKPOINT_STATUSES, recognized, withStatus));
        out.add(checkpoint(CHECKPOINT_QUANTITIES, parsed, rows));
        if (!plan.planned().isEmpty()) {
            int present = (int) plan.planned().stream().filter(p -> isAlreadyPresent(plan, p)).count();
            out.add(checkpoint(CHECKPOINT_PLANNED_POSITIONS, plan.stats().plannedPositions.get(),
                    plan.planned().size() - present));
        }
        return out;
    }

    private static Checkpoint checkpoint(String code, int passed, int total) {
        String result = passed >= total ? "PASSED" : passed * 10 >= total * 9 ? "WARNED" : "FAILED";
        return new Checkpoint(code, result, passed, total, Map.of());
    }

    // ------------------------------------------------------------------ helpers

    /** Gets or creates the placeholder category and base material of the imported project materials. */
    private Long[] importCatalogue() {
        synchronized (DeliveriesSectionWriter.class) {
            Long category = entityManager.createQuery("select c.id from MaterialCategoryEntity c where c.code = :c",
                    Long.class).setParameter("c", IMPORT_CATEGORY_CODE).getResultStream().findFirst()
                    .orElseGet(() -> {
                        MaterialCategoryEntity e = new MaterialCategoryEntity();
                        e.setCode(IMPORT_CATEGORY_CODE);
                        e.setNameRU("Импорт из таблицы");
                        e.setNamePL("Import z arkusza");
                        entityManager.persist(e);
                        entityManager.flush();
                        return e.getId();
                    });
            Long material = entityManager.createQuery("select m.id from MaterialEntity m where m.code = :c",
                    Long.class).setParameter("c", IMPORT_MATERIAL_CODE).getResultStream().findFirst()
                    .orElseGet(() -> {
                        MaterialEntity e = new MaterialEntity();
                        e.setCode(IMPORT_MATERIAL_CODE);
                        e.setNameRU("Позиция из таблицы");
                        e.setNamePL("Pozycja z arkusza");
                        entityManager.persist(e);
                        entityManager.flush();
                        return e.getId();
                    });
            return new Long[] {category, material};
        }
    }

    private Map<String, Long> categoryIndex() {
        Map<String, Long> index = new HashMap<>();
        deliveryCategoryDao.findAll().forEach(c -> {
            if (c.isActive()) {
                for (String name : new String[] {c.getCode(), c.getNamePL(), c.getNameRU()}) {
                    String k = fold(name);
                    if (!k.isEmpty()) {
                        index.putIfAbsent(k, c.getId());
                    }
                }
            }
        });
        return index;
    }

    private static Long categoryOf(Map<String, Long> categories, DeliveryRow row) {
        String k = fold(row.category());
        return k.isEmpty() ? null : categories.get(k);
    }

    private static OrderMeta meta(DeliveryRow row, Map<String, Long> categories) {
        return new OrderMeta(trimToNull(row.orderRef()), trimToNull(row.link()), expectedDate(row),
                categoryOf(categories, row));
    }

    private static OrderMeta mergeMeta(OrderMeta first, OrderMeta next) {
        return new OrderMeta(first.reference(), first.link() != null ? first.link() : next.link(),
                first.expectedDate() != null ? first.expectedDate() : next.expectedDate(),
                first.categoryId() != null ? first.categoryId() : next.categoryId());
    }

    /** The delivery date, else the order date (R13.2). */
    static LocalDate expectedDate(DeliveryRow row) {
        LocalDate d = parseDate(row.deliveryTerm());
        return d != null ? d : parseDate(row.orderDate());
    }

    static LocalDate parseDate(String text) {
        String t = trimToNull(text);
        if (t == null) {
            return null;
        }
        try {
            return LocalDate.parse(t.length() > 10 ? t.substring(0, 10) : t);
        } catch (RuntimeException e) {
            try {
                return LocalDate.parse(t, DOTTED);
            } catch (RuntimeException ignored) {
                return null;
            }
        }
    }

    /** {@code Zamówienie 3} and {@code 3} are one order: the last number of the text, else the folded text. */
    static String orderKey(String orderRef) {
        String t = trimToNull(orderRef);
        if (t == null) {
            return null;
        }
        Matcher m = DIGITS.matcher(t);
        return m.find() ? "n:" + Integer.parseInt(m.group(1)) : "t:" + fold(t);
    }

    /** Net purchase price: the sheet net price, else the 23 % gross price taken back to net. */
    static BigDecimal purchaseNet(DeliveryRow row) {
        BigDecimal net = positive(row.netPrice());
        if (net != null) {
            return net.setScale(2, RoundingMode.HALF_UP);
        }
        BigDecimal gross = positive(row.grossPrice23());
        return gross == null ? null : gross.divide(VAT_PURCHASE, 2, RoundingMode.HALF_UP);
    }

    /** Net sale price: the 8 % gross price taken back to net. */
    static BigDecimal saleNet(DeliveryRow row) {
        BigDecimal gross = positive(row.grossPrice8());
        return gross == null ? null : gross.divide(VAT_SALE, 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal positive(BigDecimal v) {
        return v == null || v.signum() <= 0 ? null : v;
    }

    private static String materialName(DeliveryRow row) {
        String product = trimToNull(row.product());
        String model = trimToNull(row.model());
        if (product == null) {
            return model;
        }
        return model == null || model.equalsIgnoreCase(product) ? product : product + " " + model;
    }

    static String notes(DeliveryRow row) {
        List<String> parts = new ArrayList<>();
        add(parts, null, row.qtyNote());
        add(parts, "Lokalizacja", row.location());
        add(parts, "Sklep", row.shop());
        add(parts, null, row.comment());
        add(parts, "Proforma", row.proFormaStatus());
        String joined = String.join("; ", parts);
        String link = trimToNull(row.link());
        if (link != null && link.length() > MAX_LINK && linkStored(row)) {
            // a link that does not fit the material column goes first, so the cut of a long note never reaches it
            joined = joined.isEmpty() ? LINK_LABEL + link : LINK_LABEL + link + "; " + joined;
        }
        return joined.isEmpty() ? null : cut(joined, MAX_NOTES);
    }

    private static final String LINK_LABEL = "Link: ";

    /** The link for the material link column, or {@code null} when the row has no link or it is too long. */
    static String materialLink(DeliveryRow row) {
        String link = trimToNull(row.link());
        return link != null && link.length() <= MAX_LINK ? link : null;
    }

    /** True unless the row has a link that fits neither the material link column nor the position note. */
    static boolean linkStored(DeliveryRow row) {
        String link = trimToNull(row.link());
        return link == null || link.length() <= MAX_LINK || link.length() + LINK_LABEL.length() <= MAX_NOTES;
    }

    private static void add(List<String> parts, String label, String value) {
        String v = trimToNull(value);
        if (v != null) {
            parts.add(label == null ? v : label + ": " + v);
        }
    }

    private Long unitId(String qtyNote) {
        String code = unitCode(qtyNote);
        return unitDao.findByCode(code).or(() -> unitDao.findByCode(DEFAULT_UNIT_CODE))
                .orElseGet(() -> unitDao.findAll().iterator().next()).getId();
    }

    /** The unit named at the start of the quantity note ({@code m2 +zapas}, {@code м2}, {@code m.p}), else piece. */
    static String unitCode(String qtyNote) {
        String t = trimToNull(qtyNote);
        if (t == null) {
            return DEFAULT_UNIT_CODE;
        }
        String token = t.split("[\\s+]", 2)[0].toLowerCase(Locale.ROOT)
                .replace("м", "m").replace("²", "2").replace(".", "");
        return switch (token) {
            case "m2" -> "m2";
            case "m3" -> "m3";
            case "mb", "mp" -> "mb";
            case "kpl" -> "kpl";
            default -> DEFAULT_UNIT_CODE;
        };
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static String trimToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    private static String fold(String s) {
        if (s == null) {
            return "";
        }
        String f = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "")
                .replace('ł', 'l').replace('Ł', 'L');
        return f.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
    }
}
