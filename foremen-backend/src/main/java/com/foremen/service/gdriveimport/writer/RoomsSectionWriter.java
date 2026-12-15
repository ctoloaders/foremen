package com.foremen.service.gdriveimport.writer;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.persistence.EntityManager;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.RoomDao;
import com.foremen.dao.RoomTypeDao;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.MeasureSource;
import com.foremen.dao.model.RoomEntity;
import com.foremen.dao.model.RoomTypeEntity;
import com.foremen.service.RoomService;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.dao.model.DecisionEntity;
import com.foremen.service.gdriveimport.decision.DecisionCandidates;
import com.foremen.service.gdriveimport.decision.DecisionRequiredException;
import com.foremen.service.gdriveimport.decision.GdriveImportDecisionService;
import com.foremen.service.gdriveimport.decision.ReferenceFloorArea;
import com.foremen.service.gdriveimport.parse.DecisionRequest;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseOutcome;
import com.foremen.service.gdriveimport.parse.ParseModel;
import com.foremen.service.gdriveimport.parse.ParseModel.Room;
import com.foremen.service.gdriveimport.parse.ParseModel.RoomMetrics;
import com.foremen.service.gdriveimport.report.ReportCodes;
import com.foremen.service.gdriveimport.section.DeletePlan;
import com.foremen.service.gdriveimport.section.DeletePlan.KeptRecord;
import com.foremen.service.gdriveimport.section.EditedAfterImportPartitioner;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionFailedException;
import com.foremen.service.gdriveimport.section.SectionWriter;
import com.foremen.service.gdriveimport.section.UnitOutcome;
import com.foremen.service.gdriveimport.roomtype.CatalogueEntry;
import com.foremen.service.gdriveimport.roomtype.Detected;
import com.foremen.service.gdriveimport.roomtype.RoomTypeAssigner;
import com.foremen.service.gdriveimport.roomtype.RoomTypeDetector;
import com.foremen.service.gdriveimport.validate.Tolerances;
import com.foremen.service.model.RoomServiceExtendedModel;
import com.foremen.service.roomsimport.classify.RoomTypeResolver;
import com.foremen.service.roomsimport.classify.RoomTypeResolver.RoomTypeOption;

/**
 * FOR-05-04b task 4.2 (Requirements 5.3 to 5.6, 21.1) - the {@code ROOMS} section. One unit per room column
 * that has data (the parser already skipped empty columns and de-duplicated names: {@code salon},
 * {@code salon 2}, {@code Room <n>} for a numeric or empty header). A unit creates the room through
 * {@link RoomService#create(List)} with manual dimensions and no geometry, and marks it AI-imported in the
 * same transaction. The room type comes from {@link RoomTypeResolver}; an unresolved name gets the neutral
 * type {@value #NEUTRAL_TYPE_CODE} and a warning. Metrics the room model has no field for are listed once
 * per workbook as {@code unmappedMetric}.
 *
 * <p>The room model has no column for an explanation. The source column (and header row) of each room is
 * therefore carried in the report entries of the section ({@code roomNameGenerated}, {@code roomNameDuplicate},
 * {@code roomTypeUnresolved}) and in the audit trail of the create; it is not stored on the room.
 */
@Component
public class RoomsSectionWriter implements SectionWriter<RoomsSectionWriter.Plan> {

    public static final String SHEET = "Wymiary";
    /** Code of the neutral room type used when the name does not resolve. */
    public static final String NEUTRAL_TYPE_CODE = "pokoj";
    public static final String CHECKPOINT_ROOMS_CREATED = "roomsCreated";
    public static final String CHECKPOINT_FLOOR_AREA = "floorAreaMatches";
    public static final String CHECKPOINT_UNMAPPED = "unmappedMetrics";
    public static final String CHECKPOINT_ROOM_TYPES = "roomTypesResolved";

    /** One room to write; {@code generated} = the header was numeric or empty, {@code duplicate} = a repeated name. */
    public record Item(Room room, boolean generated, boolean duplicate) {
    }

    /**
     * @param items          rooms with data, in column order
     * @param columnsTotal   room columns of the sheet (with and without data)
     * @param totals         the {@code sum} column
     * @param unmappedMetrics metrics without a room field
     * @param existing       FOR-05-04c (Requirement 17.3): the rooms the project already holds, by normalized name;
     *                       a room found here is skipped and counted in {@code alreadyPresent}
     * @param alreadyPresent number of rooms skipped because their name already exists
     * @param assigned       FOR-05-04c (Requirement 21): the room type of every room to create, by room label
     *                       (see {@link #labelOf}); computed once in {@code parse} with one detector call
     * @param referenceArea  FOR-05-04c (Requirement 25.10): the floor area the user chose in the {@code FLOOR_AREA}
     *                       decision, or {@code null}; it changes no room
     */
    public record Plan(List<Item> items, int columnsTotal, RoomMetrics totals, List<String> unmappedMetrics,
                       NaturalKeyIndex<Room> existing, AtomicInteger alreadyPresent,
                       Map<String, RoomTypeAssigner.Assigned> assigned, BigDecimal referenceArea) {

        public Plan(List<Item> items, int columnsTotal, RoomMetrics totals, List<String> unmappedMetrics,
                    NaturalKeyIndex<Room> existing, AtomicInteger alreadyPresent,
                    Map<String, RoomTypeAssigner.Assigned> assigned) {
            this(items, columnsTotal, totals, unmappedMetrics, existing, alreadyPresent, assigned, null);
        }

        public Plan {
            assigned = assigned == null ? Map.of() : Map.copyOf(assigned);
        }

        public Plan(List<Item> items, int columnsTotal, RoomMetrics totals, List<String> unmappedMetrics,
                    NaturalKeyIndex<Room> existing, AtomicInteger alreadyPresent) {
            this(items, columnsTotal, totals, unmappedMetrics, existing, alreadyPresent, Map.of());
        }
    }

    /** Name that is resolved and sent to the detector: the header text, else the generated name. */
    static String labelOf(Room room) {
        return room.rawName() != null && !room.rawName().isBlank() ? room.rawName() : room.name();
    }

    /** Entity type of a kept room in the delete report. */
    public static final String ENTITY_TYPE = "ROOM";

    private final RoomService roomService;
    private final RoomDao roomDao;
    private final RoomTypeDao roomTypeDao;
    private final GdriveImportProperties properties;
    private final GdriveImportJobDao jobDao;
    private final EntityManager entityManager;
    private final RoomTypeDetector roomTypeDetector;
    private final TransactionTemplate tx;
    private final GdriveImportDecisionService decisionService;

    public RoomsSectionWriter(RoomService roomService, RoomDao roomDao, RoomTypeDao roomTypeDao,
                              GdriveImportProperties properties, GdriveImportJobDao jobDao,
                              EntityManager entityManager, PlatformTransactionManager transactionManager,
                              RoomTypeDetector roomTypeDetector) {
        this(roomService, roomDao, roomTypeDao, properties, jobDao, entityManager, transactionManager,
                roomTypeDetector, null);
    }

    @Autowired
    public RoomsSectionWriter(RoomService roomService, RoomDao roomDao, RoomTypeDao roomTypeDao,
                              GdriveImportProperties properties, GdriveImportJobDao jobDao,
                              EntityManager entityManager, PlatformTransactionManager transactionManager,
                              RoomTypeDetector roomTypeDetector, GdriveImportDecisionService decisionService) {
        this.decisionService = decisionService;
        this.roomTypeDetector = roomTypeDetector;
        this.jobDao = jobDao;
        this.entityManager = entityManager;
        this.roomService = roomService;
        this.roomDao = roomDao;
        this.roomTypeDao = roomTypeDao;
        this.properties = properties;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Override
    public GdriveImportSectionCode code() {
        return GdriveImportSectionCode.ROOMS;
    }

    /**
     * FOR-05-04c (Requirements 24.2, 24.10): runs before the delete step, so a replace deletes no room while a
     * floor-area decision is open.
     */
    @Override
    public void precheck(SectionContext context) {
        decidedArea(context);
    }

    /**
     * The area chosen by the user: {@code null} when the group needs no decision, the resolved value when the job
     * holds a resolved {@code FLOOR_AREA}.
     *
     * @throws DecisionRequiredException when a decision is needed and none is resolved
     */
    private BigDecimal decidedArea(SectionContext context) {
        // Before the group is parsed, so wymiaryFloorSum is recorded as decidedByUser (Requirement 25.10c).
        if (decisionService != null) {
            decisionService.resolvedFor(context.jobId(), DecisionCandidates.FLOOR_AREA)
                    .ifPresent(d -> context.decided(d.getDecisionCode(), d.getChosenCode()));
        }
        ParseOutcome outcome = context.parseOwnOutcome(ParseGroup.WYMIARY);
        if (outcome.decision().isEmpty()) {
            return null;
        }
        DecisionRequest request = outcome.decision().get();
        Optional<DecisionEntity> resolved = decisionService == null ? Optional.empty()
                : decisionService.resolvedFor(context.jobId(), request.code());
        if (resolved.isPresent()) {
            return ReferenceFloorArea.of(resolved.get());
        }
        DecisionCandidates.Result candidates = DecisionCandidates.buildFloorArea(
                outcome.result().dataAs(ParseModel.WymiaryData.class), Tolerances.from(properties));
        throw new DecisionRequiredException(code().name(), request, candidates, DecisionCandidates.UNIT_AREA);
    }

    @Override
    public Plan parse(SectionContext context) {
        BigDecimal decided = decidedArea(context);
        var result = context.parseOwn(ParseGroup.WYMIARY);
        if (result == null || !result.ok() || result.data() == null) {
            throw new SectionFailedException("error.gdriveImport.parseFailed");
        }
        ParseModel.WymiaryData data = result.dataAs(ParseModel.WymiaryData.class);
        List<Item> items = new ArrayList<>();
        for (Room room : data.rooms()) {
            boolean generated = room.rawName() == null || room.rawName().isBlank();
            boolean duplicate = !generated && !room.rawName().trim().equals(room.name());
            items.add(new Item(room, generated, duplicate));
            if (generated) {
                context.report().entry(ReportCodes.ROOM_NAME_GENERATED, SHEET, rowOf(room),
                        Map.of("name", room.name(), "column", room.column()));
            } else if (duplicate) {
                context.report().entry(ReportCodes.ROOM_NAME_DUPLICATE, SHEET, rowOf(room),
                        Map.of("name", room.name(), "original", room.rawName(), "column", room.column()));
            }
        }
        for (String metric : data.unmappedMetrics()) {
            int row = result.diagnostics().stream()
                    .filter(d -> "unmappedMetric".equals(d.code()) && metric.equals(d.detail()))
                    .map(d -> rowOfCell(d.cell())).findFirst().orElse(0);
            context.report().entry(ReportCodes.UNMAPPED_METRIC, SHEET, row, Map.of("metric", metric));
        }
        int columns = data.roomColumns().isEmpty() ? items.size() : data.roomColumns().size();
        NaturalKeyIndex<Room> existing = tx.execute(status ->
                NaturalKeyIndexes.Rooms.load(roomDao, context.projectId()));
        Map<String, RoomTypeAssigner.Assigned> assigned = assignTypes(items, existing);
        return new Plan(List.copyOf(items), columns, data.totals(), data.unmappedMetrics(), existing,
                new AtomicInteger(), assigned, decided);
    }

    /**
     * FOR-05-04c (Requirements 21.1, 21.2, 21.9, 21.10): reads the catalogue once, collects the names of the rooms
     * that will be created (not {@code alreadyPresent}), sends the names the exact resolver leaves open to the
     * detector in one call, and assigns every name. A failing detector is not an error.
     */
    private Map<String, RoomTypeAssigner.Assigned> assignTypes(List<Item> items, NaturalKeyIndex<Room> existing) {
        List<CatalogueEntry> catalogue = tx.execute(status -> {
            List<CatalogueEntry> out = new ArrayList<>();
            roomTypeDao.findAll().forEach(t -> {
                if (t.isActive()) {
                    out.add(new CatalogueEntry(t.getId(), t.getCode(), t.getNameRU(), t.getNamePL()));
                }
            });
            return out;
        });
        List<String> names = items.stream().map(Item::room)
                .filter(r -> existing == null || !existing.exists(r))
                .map(RoomsSectionWriter::labelOf).distinct().toList();
        double minConfidence = properties.roomTypeMinConfidence();
        // names the exact resolver does not settle are the only ones the detector may see
        List<String> unresolved = RoomTypeAssigner.assign(names, catalogue, Map.of(), minConfidence).entrySet()
                .stream().filter(e -> e.getValue().method() != RoomTypeAssigner.Method.EXACT)
                .map(Map.Entry::getKey).toList();
        Map<String, Detected> answers = Map.of();
        if (!unresolved.isEmpty() && roomTypeDetector != null) {
            try {
                RoomTypeDetector.Result result = roomTypeDetector.detect(unresolved, catalogue);
                if (result != null) {
                    answers = result.answers();
                }
            } catch (RuntimeException e) {
                answers = Map.of(); // Requirement 21.9: the rule-based fallback and the neutral type take over
            }
        }
        return RoomTypeAssigner.assign(names, catalogue, answers, minConfidence);
    }

    /**
     * FOR-05-04c (Requirements 12.1, 13.2, 16.1): rooms tagged {@code ROOMS} are split by
     * {@link EditedAfterImportPartitioner}; the unedited ones are deleted one per unit through
     * {@link RoomService#deleteById}, the edited ones are kept and listed.
     */
    @Override
    public DeletePlan delete(SectionContext context) {
        Map<Long, LocalDateTime> finished = new HashMap<>();
        EditedAfterImportPartitioner.Partition<RoomEntity> parts = tx.execute(status -> {
            List<RoomEntity> tagged = roomDao.findByProjectId(context.projectId()).stream()
                    .filter(r -> r.getImportJobId() != null && code().name().equals(r.getImportSectionCode()))
                    .toList();
            return EditedAfterImportPartitioner.partition(tagged, RoomEntity::getImportJobId,
                    RoomEntity::getUpdatedDate,
                    jobId -> finished.computeIfAbsent(jobId, id -> jobDao.findById(id)
                            .map(GdriveImportJobEntity::getFinishedAt).orElse(null)));
        });
        List<Long> ids = parts.toDelete().stream().map(RoomEntity::getId).toList();
        List<KeptRecord> kept = parts.kept().stream()
                .map(r -> KeptRecord.editedAfterImport(ENTITY_TYPE, r.getId())).toList();
        return DeletePlan.of(ids.size(), kept, i -> {
            tx.executeWithoutResult(status -> roomService.deleteById(ids.get(i)));
            return UnitOutcome.SUCCEEDED;
        });
    }

    @Override
    public int total(Plan parsed) {
        return parsed.items().size();
    }

    @Override
    public UnitOutcome writeUnit(SectionContext context, Plan plan, int index) {
        Item item = plan.items().get(index);
        Room room = item.room();
        if (plan.existing() != null && plan.existing().exists(room)) {
            plan.alreadyPresent().incrementAndGet();
            context.report().entry(ReportCodes.ALREADY_PRESENT, SHEET, rowOf(room),
                    Map.of("name", room.name()));
            return UnitOutcome.SKIPPED;
        }
        RoomTypeAssigner.Assigned assigned = plan.assigned().get(labelOf(room));
        if (assigned == null) {
            assigned = legacyAssign(room);
        }
        Long typeId = assigned.roomTypeId();
        if (typeId == null) {
            throw new IllegalStateException("No room type available");
        }
        boolean unresolved = assigned.method() == RoomTypeAssigner.Method.UNKNOWN;
        RoomServiceExtendedModel model = toModel(context.projectId(), typeId, room);
        tx.executeWithoutResult(status -> {
            List<RoomServiceExtendedModel> created = roomService.create(List.of(model));
            RoomEntity entity = roomDao.findById(created.get(0).getId()).orElseThrow();
            tag(entity, context);
            entity.setAiImported(true);
            roomDao.save(entity);
            // The provenance columns are insert-only (updatable = false) and RoomService.create has already
            // inserted the row, so the tag set above is written with one targeted update in the same transaction.
            entityManager.createNativeQuery(
                    "UPDATE rooms SET import_job_id = :jobId, import_section_code = :code WHERE id = :id")
                    .setParameter("jobId", entity.getImportJobId())
                    .setParameter("code", entity.getImportSectionCode())
                    .setParameter("id", entity.getId()).executeUpdate();
        });
        if (unresolved) {
            context.report().entry(ReportCodes.ROOM_TYPE_UNRESOLVED, SHEET, rowOf(room),
                    Map.of("name", room.name(), "column", room.column(), "fallback", NEUTRAL_TYPE_CODE));
        } else if (assigned.method() == RoomTypeAssigner.Method.AI
                || assigned.method() == RoomTypeAssigner.Method.RULE) {
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("name", room.name());
            params.put("code", assigned.code());
            params.put("method", assigned.method().name());
            if (assigned.method() == RoomTypeAssigner.Method.AI) {
                params.put("confidence", assigned.confidence());
            }
            context.report().entry(ReportCodes.ROOM_TYPE_DETECTED, SHEET, rowOf(room), params);
        }
        return item.generated() || item.duplicate() || unresolved ? UnitOutcome.WARNED : UnitOutcome.SUCCEEDED;
    }

    @Override
    public List<Checkpoint> checkpoints(SectionContext context, Plan plan) {
        List<RoomEntity> rooms = tx.execute(status -> roomDao.findByProjectId(context.projectId()).stream()
                .filter(RoomEntity::isAiImported).toList());
        int created = rooms.size();
        int present = plan.alreadyPresent().get();
        int expected = plan.items().size() - present;
        List<Checkpoint> out = new ArrayList<>();
        out.add(new Checkpoint(CHECKPOINT_ROOMS_CREATED, created >= expected ? "PASSED" : "WARNED",
                Math.min(created, expected), expected,
                Map.of("columns", plan.columnsTotal(), "alreadyPresent", present)));
        // FOR-05-04c (Requirement 25.10b): the chosen area is the expected value; no room is adjusted to it.
        boolean decided = plan.referenceArea() != null;
        BigDecimal declared = decided ? plan.referenceArea()
                : plan.totals() == null ? null : plan.totals().floorArea();
        if (declared == null) {
            out.add(new Checkpoint(CHECKPOINT_FLOOR_AREA, "SKIPPED", 0, 0, Map.of()));
        } else {
            BigDecimal sum = rooms.stream().map(RoomEntity::getFloorArea).filter(v -> v != null)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            Tolerances.Band band = Tolerances.from(properties).band(sum.subtract(declared), Tolerances.Unit.QUANTITY);
            boolean match = band == Tolerances.Band.PASS;
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("expected", declared);
            params.put("actual", sum);
            params.put("band", band.name());
            params.put("difference", sum.subtract(declared));
            out.add(new Checkpoint(CHECKPOINT_FLOOR_AREA, match ? "PASSED" : "WARNED", match ? 1 : 0, 1, params));
            if (decided && !match) {
                Map<String, Object> decidedParams = new LinkedHashMap<>();
                decidedParams.put("chosen", declared);
                decidedParams.put("written", sum);
                decidedParams.put("difference", sum.subtract(declared));
                decidedParams.put("chosenCode", decisionService == null ? null
                        : decisionService.resolvedFor(context.jobId(), DecisionCandidates.FLOOR_AREA)
                                .map(DecisionEntity::getChosenCode).orElse(null));
                context.report().entry(ReportCodes.FLOOR_AREA_DECIDED, SHEET, 0, decidedParams);
            }
        }
        Long typedCount = tx.execute(status -> roomDao.findByProjectId(context.projectId()).stream()
                .filter(RoomEntity::isAiImported)
                .filter(r -> r.getRoomType() != null && !NEUTRAL_TYPE_CODE.equalsIgnoreCase(r.getRoomType().getCode()))
                .count());
        int typed = typedCount == null ? 0 : typedCount.intValue();
        out.add(new Checkpoint(CHECKPOINT_ROOM_TYPES, typed >= created ? "PASSED" : "WARNED", typed, created,
                Map.of("neutral", created - typed)));
        int unmapped = plan.unmappedMetrics().size();
        out.add(new Checkpoint(CHECKPOINT_UNMAPPED, unmapped == 0 ? "PASSED" : "WARNED", unmapped == 0 ? 1 : 0, 1,
                Map.of("count", unmapped)));
        return out;
    }

    // ------------------------------------------------------------------ helpers

    /** Only for a plan built without a pre-pass (no assignment for the room): the FOR-05-04b per-room lookup. */
    private RoomTypeAssigner.Assigned legacyAssign(Room room) {
        List<RoomTypeEntity> types = new ArrayList<>();
        roomTypeDao.findAll().forEach(t -> {
            if (t.isActive()) {
                types.add(t);
            }
        });
        Long id = resolveType(types, room).roomTypeId();
        if (id != null) {
            RoomTypeEntity t = types.stream().filter(e -> id.equals(e.getId())).findFirst().orElseThrow();
            return new RoomTypeAssigner.Assigned(id, t.getCode(), RoomTypeAssigner.Method.EXACT, null);
        }
        RoomTypeEntity neutral = neutralType(types)
                .orElseThrow(() -> new IllegalStateException("No room type available"));
        return new RoomTypeAssigner.Assigned(neutral.getId(), neutral.getCode(), RoomTypeAssigner.Method.UNKNOWN,
                null);
    }

    /** Resolves by the header text, then by the header without its de-duplication counter ("salon 2"). */
    RoomTypeResolver.Resolution resolveType(List<RoomTypeEntity> types, Room room) {
        List<RoomTypeOption> catalogue = types.stream()
                .map(t -> new RoomTypeOption(t.getId(), t.getCode(), t.getNameRU(), t.getNamePL())).toList();
        RoomTypeResolver resolver = new RoomTypeResolver(catalogue);
        String label = room.rawName() != null && !room.rawName().isBlank() ? room.rawName() : room.name();
        RoomTypeResolver.Resolution r = resolver.resolve(null, null, label, room.name());
        if (r.roomTypeId() == null) {
            String stripped = label.replaceAll("[\\s._-]*\\d+\\s*$", "").trim();
            if (!stripped.isEmpty() && !stripped.equals(label)) {
                r = resolver.resolve(null, null, stripped, room.name());
            }
        }
        return r;
    }

    private static java.util.Optional<RoomTypeEntity> neutralType(List<RoomTypeEntity> types) {
        return types.stream().filter(t -> NEUTRAL_TYPE_CODE.equalsIgnoreCase(t.getCode())).findFirst()
                .or(() -> types.stream().findFirst());
    }

    static RoomServiceExtendedModel toModel(Long projectId, Long typeId, Room room) {
        RoomMetrics m = room.metrics();
        RoomServiceExtendedModel model = new RoomServiceExtendedModel();
        model.setProjectId(projectId);
        model.setRoomTypeId(typeId);
        model.setLabel(room.name());
        model.setFloorArea(m.floorArea());
        model.setFloorAreaSource(source(m.floorArea()));
        model.setWallArea(m.wallArea());
        model.setWallAreaSource(source(m.wallArea()));
        model.setPerimeter(m.perimeter());
        model.setPerimeterSource(source(m.perimeter()));
        model.setCeilingHeight(m.ceilingHeight());
        model.setDoorCount(toInt(m.doorCount()));
        model.setDoorHeight(m.doorHeight());
        model.setDoorHeightSource(source(m.doorHeight()));
        model.setDoorWidth(m.doorWidth());
        model.setDoorWidthSource(source(m.doorWidth()));
        model.setDoorArea(m.doorArea());
        model.setDoorAreaSource(source(m.doorArea()));
        model.setWindowHeight(m.windowHeight());
        model.setWindowHeightSource(source(m.windowHeight()));
        model.setWindowWidth(m.windowWidth());
        model.setWindowWidthSource(source(m.windowWidth()));
        model.setWindowArea(m.windowArea());
        model.setWindowAreaSource(source(m.windowArea()));
        model.setInternalCorners(toInt(m.innerCorners()));
        model.setWallGap(m.missingWall());
        model.setWallGapSource(source(m.missingWall()));
        model.setFinishGap(m.missingFinish());
        model.setFinishGapSource(source(m.missingFinish()));
        return model;
    }

    private static MeasureSource source(BigDecimal value) {
        return value == null ? null : MeasureSource.MANUAL;
    }

    private static Integer toInt(BigDecimal value) {
        return value == null ? null : value.setScale(0, java.math.RoundingMode.HALF_UP).intValue();
    }

    private static int rowOf(Room room) {
        return room.row() == null ? 0 : room.row();
    }

    private static int rowOfCell(String cell) {
        if (cell == null) {
            return 0;
        }
        String digits = cell.replaceAll("\\D+", "");
        return digits.isEmpty() ? 0 : Integer.parseInt(digits);
    }
}
