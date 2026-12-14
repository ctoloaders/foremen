package com.foremen.service.gdriveimport.writer;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.dao.RoomDao;
import com.foremen.dao.RoomTypeDao;
import com.foremen.dao.model.MeasureSource;
import com.foremen.dao.model.RoomEntity;
import com.foremen.dao.model.RoomTypeEntity;
import com.foremen.service.RoomService;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel;
import com.foremen.service.gdriveimport.parse.ParseModel.Room;
import com.foremen.service.gdriveimport.parse.ParseModel.RoomMetrics;
import com.foremen.service.gdriveimport.report.ReportCodes;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionFailedException;
import com.foremen.service.gdriveimport.section.SectionWriter;
import com.foremen.service.gdriveimport.section.UnitOutcome;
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

    /** One room to write; {@code generated} = the header was numeric or empty, {@code duplicate} = a repeated name. */
    public record Item(Room room, boolean generated, boolean duplicate) {
    }

    /**
     * @param items          rooms with data, in column order
     * @param columnsTotal   room columns of the sheet (with and without data)
     * @param totals         the {@code sum} column
     * @param unmappedMetrics metrics without a room field
     */
    public record Plan(List<Item> items, int columnsTotal, RoomMetrics totals, List<String> unmappedMetrics) {
    }

    private final RoomService roomService;
    private final RoomDao roomDao;
    private final RoomTypeDao roomTypeDao;
    private final GdriveImportProperties properties;
    private final TransactionTemplate tx;

    public RoomsSectionWriter(RoomService roomService, RoomDao roomDao, RoomTypeDao roomTypeDao,
                              GdriveImportProperties properties, PlatformTransactionManager transactionManager) {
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

    @Override
    public Plan parse(SectionContext context) {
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
        return new Plan(List.copyOf(items), columns, data.totals(), data.unmappedMetrics());
    }

    @Override
    public int total(Plan parsed) {
        return parsed.items().size();
    }

    @Override
    public UnitOutcome writeUnit(SectionContext context, Plan plan, int index) {
        Item item = plan.items().get(index);
        Room room = item.room();
        List<RoomTypeEntity> types = new ArrayList<>();
        roomTypeDao.findAll().forEach(t -> {
            if (t.isActive()) {
                types.add(t);
            }
        });
        RoomTypeResolver.Resolution resolution = resolveType(types, room);
        Long typeId = resolution.roomTypeId();
        boolean unresolved = typeId == null;
        if (unresolved) {
            typeId = neutralType(types).orElseThrow(() -> new IllegalStateException("No room type available"))
                    .getId();
        }
        RoomServiceExtendedModel model = toModel(context.projectId(), typeId, room);
        tx.executeWithoutResult(status -> {
            List<RoomServiceExtendedModel> created = roomService.create(List.of(model));
            RoomEntity entity = roomDao.findById(created.get(0).getId()).orElseThrow();
            entity.setAiImported(true);
            roomDao.save(entity);
        });
        if (unresolved) {
            context.report().entry(ReportCodes.ROOM_TYPE_UNRESOLVED, SHEET, rowOf(room),
                    Map.of("name", room.name(), "column", room.column(), "fallback", NEUTRAL_TYPE_CODE));
        }
        return item.generated() || item.duplicate() || unresolved ? UnitOutcome.WARNED : UnitOutcome.SUCCEEDED;
    }

    @Override
    public List<Checkpoint> checkpoints(SectionContext context, Plan plan) {
        List<RoomEntity> rooms = tx.execute(status -> roomDao.findByProjectId(context.projectId()).stream()
                .filter(RoomEntity::isAiImported).toList());
        int created = rooms.size();
        int expected = plan.items().size();
        List<Checkpoint> out = new ArrayList<>();
        out.add(new Checkpoint(CHECKPOINT_ROOMS_CREATED, created >= expected ? "PASSED" : "WARNED",
                Math.min(created, expected), expected, Map.of("columns", plan.columnsTotal())));
        BigDecimal declared = plan.totals() == null ? null : plan.totals().floorArea();
        if (declared == null) {
            out.add(new Checkpoint(CHECKPOINT_FLOOR_AREA, "SKIPPED", 0, 0, Map.of()));
        } else {
            BigDecimal sum = rooms.stream().map(RoomEntity::getFloorArea).filter(v -> v != null)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            boolean match = sum.subtract(declared).abs().compareTo(properties.toleranceQuantity()) <= 0;
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("expected", declared);
            params.put("actual", sum);
            out.add(new Checkpoint(CHECKPOINT_FLOOR_AREA, match ? "PASSED" : "WARNED", match ? 1 : 0, 1, params));
        }
        int unmapped = plan.unmappedMetrics().size();
        out.add(new Checkpoint(CHECKPOINT_UNMAPPED, unmapped == 0 ? "PASSED" : "WARNED", unmapped == 0 ? 1 : 0, 1,
                Map.of("count", unmapped)));
        return out;
    }

    // ------------------------------------------------------------------ helpers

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
