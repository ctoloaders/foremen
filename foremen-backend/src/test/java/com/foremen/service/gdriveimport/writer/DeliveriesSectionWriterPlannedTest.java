package com.foremen.service.gdriveimport.writer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.transaction.PlatformTransactionManager;

import com.foremen.dao.DeliveryCategoryDao;
import com.foremen.dao.FinishingMaterialDao;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.GdriveImportSectionDao;
import com.foremen.dao.MeasurementUnitDao;
import com.foremen.dao.PurchasePositionDao;
import com.foremen.dao.PurchaseRequestDao;
import com.foremen.dao.model.MeasurementUnitEntity;
import com.foremen.dao.model.PositionKind;
import com.foremen.dao.model.PurchasePositionEntity;
import com.foremen.dao.model.SourcingPath;
import com.foremen.service.ProjectMaterialService;
import com.foremen.service.PurchasePositionService;
import com.foremen.service.PurchaseRequestService;
import com.foremen.service.gdriveimport.parse.ParseModel.PlannedMaterialRow;
import com.foremen.service.gdriveimport.report.ImportReportBuilder;
import com.foremen.service.gdriveimport.report.ReportCodes;
import com.foremen.service.gdriveimport.section.DeletePlan;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionProgress;
import com.foremen.service.gdriveimport.section.UnitOutcome;
import com.foremen.service.gdriveimport.writer.DeliveriesSectionWriter.DeleteUnit;
import com.foremen.service.gdriveimport.writer.DeliveriesSectionWriter.TaggedRow;
import com.foremen.service.gdriveimport.writer.PlannedPositionPlanner.Key;
import com.foremen.service.gdriveimport.writer.PlannedPositionPlanner.Planned;
import com.foremen.service.gdriveimport.writer.PlannedPositionPlanner.RoomRef;
import com.foremen.service.gdriveimport.writer.PlannedPositionPlanner.Slot;
import com.foremen.service.gdriveimport.writer.PlannedPositionPlanner.Status;
import com.foremen.service.gdriveimport.writer.PlannedPositionPlanner.TypeRef;
import com.foremen.service.gdriveimport.writer.PlannedPositionPlanner.Work;
import com.foremen.service.model.PurchasePositionServiceExtendedModel;

import jakarta.persistence.EntityManager;

/**
 * FOR-05-04d task 4.2 - planned materials of {@code Harmonogram dostaw} (room and type, no product) become
 * approval-workflow positions: unique and ambiguous work match, no match, unresolved room, rerun and delete.
 *
 * <p>Validates: FOR-05-04b Requirement 13, FOR-11 position approvals
 */
class DeliveriesSectionWriterPlannedTest {

    private static final List<RoomRef> ROOMS = List.of(new RoomRef(1L, "Przedpokój"), new RoomRef(2L, "Łazienka 1"),
            new RoomRef(3L, "Łazienka 2"));
    private static final List<TypeRef> TYPES = List.of(new TypeRef(10L, "tile", "Плитка", "Płytki"),
            new TypeRef(11L, "paint", "Краска", "Farba"));

    private final ImportReportBuilder report = new ImportReportBuilder();
    private final SectionContext ctx = new SectionContext(7L, 1L, 2L, null, null,
            new SectionProgress(s -> { }, 20), report, () -> false);
    private PurchasePositionService positionService;
    private DeliveriesSectionWriter writer;
    private EntityManager entityManager;

    private static PlannedMaterialRow row(String room, String type, int rowNo) {
        return new PlannedMaterialRow(room, type, "Plytki", new BigDecimal("12.5"), "m2", "komentarz", null, rowNo);
    }

    @BeforeEach
    void setUp() {
        positionService = mock(PurchasePositionService.class);
        entityManager = mock(EntityManager.class, Mockito.RETURNS_DEEP_STUBS);
        MeasurementUnitDao unitDao = mock(MeasurementUnitDao.class);
        MeasurementUnitEntity unit = new MeasurementUnitEntity();
        unit.setId(4L);
        when(unitDao.findByCode(any())).thenReturn(Optional.of(unit));
        writer = new DeliveriesSectionWriter(mock(PurchaseRequestService.class), positionService,
                mock(ProjectMaterialService.class), unitDao, mock(DeliveryCategoryDao.class), entityManager,
                mock(PurchaseRequestDao.class), mock(PurchasePositionDao.class), mock(FinishingMaterialDao.class),
                mock(GdriveImportJobDao.class), mock(GdriveImportSectionDao.class),
                mock(PlatformTransactionManager.class));
        PurchasePositionServiceExtendedModel created = new PurchasePositionServiceExtendedModel();
        created.setId(55L);
        when(positionService.create(any(PurchasePositionServiceExtendedModel.class))).thenReturn(created);
        when(entityManager.find(PurchasePositionEntity.class, 55L)).thenReturn(new PurchasePositionEntity());
    }

    private DeliveriesSectionWriter.Plan plan(List<Planned> planned, NaturalKeyIndex<Key> existing) {
        return new DeliveriesSectionWriter.Plan(List.of(), Map.of(), new ConcurrentHashMap<>(), Map.of(), null,
                null, new DeliveriesSectionWriter.Stats(), null, new AtomicInteger(), null, planned, existing);
    }

    private List<Map<String, Object>> entries(String code) {
        return report.build().lists().getOrDefault(code, List.of());
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> params(String code) {
        return (Map<String, Object>) entries(code).get(0).get("params");
    }

    // ------------------------------------------------------------------ resolution

    @Test
    void uniqueWorkGivesTheSlotAndTheWorkLink() {
        // two lines of the same work in the room: still one work
        List<Slot> slots = List.of(new Slot(100L, 3L, 10L, 7L), new Slot(101L, 3L, 10L, 7L),
                new Slot(102L, 2L, 10L, 8L));
        Planned p = PlannedPositionPlanner.plan(row("laz2", "Plytka A", 5), ROOMS, TYPES, slots);
        assertThat(p.status()).isEqualTo(Status.READY);
        assertThat(p.roomId()).isEqualTo(3L);
        assertThat(p.typeId()).isEqualTo(10L);
        assertThat(p.bomId()).isEqualTo(100L);
        assertThat(p.workCategoryId()).isEqualTo(7L);
        assertThat(p.work()).isEqualTo(Work.UNIQUE);
    }

    @Test
    void ambiguousWorkKeepsTheSlotAndLeavesTheWorkUnset() {
        List<Slot> slots = List.of(new Slot(100L, 3L, 10L, 7L), new Slot(101L, 3L, 10L, 9L));
        Planned p = PlannedPositionPlanner.plan(row("laz2", "Plytka A", 5), ROOMS, TYPES, slots);
        assertThat(p.status()).isEqualTo(Status.READY);
        assertThat(p.bomId()).isEqualTo(100L);
        assertThat(p.workCategoryId()).isNull();
        assertThat(p.work()).isEqualTo(Work.AMBIGUOUS);
        assertThat(p.candidates()).isEqualTo(2);
    }

    @Test
    void noEstimateLineForTheRoomAndTypeIsNoMatch() {
        List<Slot> slots = List.of(new Slot(102L, 2L, 10L, 8L), new Slot(103L, 3L, 11L, 8L));
        Planned p = PlannedPositionPlanner.plan(row("laz2", "Plytka A", 5), ROOMS, TYPES, slots);
        assertThat(p.status()).isEqualTo(Status.NO_SLOT);
        assertThat(p.bomId()).isNull();
    }

    @Test
    void unknownRoomAndUnknownTypeAreUnresolved() {
        List<Slot> slots = List.of(new Slot(100L, 3L, 10L, 7L));
        assertThat(PlannedPositionPlanner.plan(row("garaz", "Plytka A", 5), ROOMS, TYPES, slots).status())
                .isEqualTo(Status.ROOM_UNRESOLVED);
        assertThat(PlannedPositionPlanner.plan(new PlannedMaterialRow("laz2", "Drzwi", "Drzwi", null, null, null,
                null, 6), ROOMS, TYPES, slots).status()).isEqualTo(Status.TYPE_UNRESOLVED);
    }

    @Test
    void roomAbbreviationNeedsTheSameNumberAndOneCandidate() {
        assertThat(PlannedPositionPlanner.resolveRoom("laz1", ROOMS).id()).isEqualTo(2L);
        assertThat(PlannedPositionPlanner.resolveRoom("przedp", ROOMS).id()).isEqualTo(1L);
        assertThat(PlannedPositionPlanner.resolveRoom("Łazienka 2", ROOMS).id()).isEqualTo(3L);
        assertThat(PlannedPositionPlanner.resolveRoom("laz", ROOMS)).isNull();
        assertThat(PlannedPositionPlanner.resolveRoom("laz3", ROOMS)).isNull();
    }

    @Test
    void secondRowOfTheSameRoomAndTypeIsADuplicate() {
        List<Slot> slots = List.of(new Slot(100L, 3L, 10L, 7L));
        List<Planned> all = PlannedPositionPlanner.planAll(List.of(row("laz2", "Plytka A", 5),
                row("Łazienka 2", "Płytki", 6)), ROOMS, TYPES, slots);
        assertThat(all.get(0).status()).isEqualTo(Status.READY);
        assertThat(all.get(1).status()).isEqualTo(Status.DUPLICATE);
    }

    // ------------------------------------------------------------------ writing

    @Test
    void uniqueMatchCreatesAnAgreedPlannedSlotPositionWithTheWorkLink() {
        Planned p = PlannedPositionPlanner.plan(row("laz2", "Plytka A", 5), ROOMS, TYPES,
                List.of(new Slot(100L, 3L, 10L, 7L)));
        assertThat(writer.writeUnit(ctx, plan(List.of(p), null), 0)).isEqualTo(UnitOutcome.SUCCEEDED);

        ArgumentCaptor<PurchasePositionServiceExtendedModel> captor =
                ArgumentCaptor.forClass(PurchasePositionServiceExtendedModel.class);
        verify(positionService).create(captor.capture());
        PurchasePositionServiceExtendedModel model = captor.getValue();
        assertThat(model.getProjectId()).isEqualTo(ctx.projectId());
        assertThat(model.getKind()).isEqualTo(PositionKind.FINISHING);
        assertThat(model.getSourcingPath()).isEqualTo(SourcingPath.AGREED);
        assertThat(model.getPlannedMaterialId()).isNull();
        assertThat(model.getEstimateReferenceId()).isEqualTo(100L);
        assertThat(model.getWorkCategoryId()).isEqualTo(7L);
        assertThat(model.getQuantity()).isEqualByComparingTo("12.5");
        assertThat(model.getUnitId()).isEqualTo(4L);
        assertThat(model.getNotes()).contains("laz2").contains("komentarz");
        assertThat(entries(ReportCodes.PLANNED_MATERIAL_WORK_UNRESOLVED)).isEmpty();
    }

    @Test
    void ambiguousMatchCreatesThePositionWithoutWorkAndReports() {
        Planned p = PlannedPositionPlanner.plan(row("laz2", "Plytka A", 5), ROOMS, TYPES,
                List.of(new Slot(100L, 3L, 10L, 7L), new Slot(101L, 3L, 10L, 9L)));
        assertThat(writer.writeUnit(ctx, plan(List.of(p), null), 0)).isEqualTo(UnitOutcome.WARNED);

        ArgumentCaptor<PurchasePositionServiceExtendedModel> captor =
                ArgumentCaptor.forClass(PurchasePositionServiceExtendedModel.class);
        verify(positionService).create(captor.capture());
        assertThat(captor.getValue().getWorkCategoryId()).isNull();
        assertThat(captor.getValue().getEstimateReferenceId()).isEqualTo(100L);
        assertThat(entries(ReportCodes.PLANNED_MATERIAL_WORK_UNRESOLVED)).hasSize(1);
        assertThat(entries(ReportCodes.PLANNED_MATERIAL_WORK_UNRESOLVED).get(0)).containsEntry("row", 5);
        assertThat(params(ReportCodes.PLANNED_MATERIAL_WORK_UNRESOLVED)).containsEntry("reason", "ambiguous")
                .containsEntry("candidates", 2);
    }

    @Test
    void noMatchCreatesNothingAndReportsTheWorkUnresolved() {
        Planned p = PlannedPositionPlanner.plan(row("laz2", "Plytka A", 5), ROOMS, TYPES, List.of());
        assertThat(writer.writeUnit(ctx, plan(List.of(p), null), 0)).isEqualTo(UnitOutcome.WARNED);
        verify(positionService, never()).create(any(PurchasePositionServiceExtendedModel.class));
        assertThat(params(ReportCodes.PLANNED_MATERIAL_WORK_UNRESOLVED)).containsEntry("reason", "noEstimateLine");
    }

    @Test
    void unresolvedRoomCreatesNothingAndReports() {
        Planned p = PlannedPositionPlanner.plan(row("garaz", "Plytka A", 8), ROOMS, TYPES,
                List.of(new Slot(100L, 3L, 10L, 7L)));
        assertThat(writer.writeUnit(ctx, plan(List.of(p), null), 0)).isEqualTo(UnitOutcome.WARNED);
        verify(positionService, never()).create(any(PurchasePositionServiceExtendedModel.class));
        assertThat(entries(ReportCodes.PLANNED_MATERIAL_ROOM_UNRESOLVED)).hasSize(1);
    }

    @Test
    void rerunCreatesNoDuplicates() {
        Planned p = PlannedPositionPlanner.plan(row("laz2", "Plytka A", 5), ROOMS, TYPES,
                List.of(new Slot(100L, 3L, 10L, 7L)));
        // the project already holds a position for room 3 and type 10 (the first run)
        NaturalKeyIndex<Key> existing = key -> key.equals(new Key(3L, 10L));
        DeliveriesSectionWriter.Plan plan = plan(List.of(p), existing);
        assertThat(writer.writeUnit(ctx, plan, 0)).isEqualTo(UnitOutcome.SKIPPED);
        verify(positionService, never()).create(any(PurchasePositionServiceExtendedModel.class));
        assertThat(plan.alreadyPresent().get()).isEqualTo(1);
        assertThat(entries(DeliveriesSectionWriter.ALREADY_PRESENT)).hasSize(1);
        // counted in the section total, and the checkpoint has nothing left to create
        assertThat(writer.total(plan)).isEqualTo(1);
        assertThat(writer.checkpoints(ctx, plan).stream()
                .filter(c -> c.code().equals(DeliveriesSectionWriter.CHECKPOINT_PLANNED_POSITIONS)).toList())
                .singleElement().satisfies(c -> assertThat(c.total()).isZero());
    }

    @Test
    void checkpointCountsCreatedAgainstTheRowsThatCouldBeWritten() {
        Planned ok = PlannedPositionPlanner.plan(row("laz2", "Plytka A", 5), ROOMS, TYPES,
                List.of(new Slot(100L, 3L, 10L, 7L)));
        Planned noRoom = PlannedPositionPlanner.plan(row("garaz", "Plytka A", 6), ROOMS, TYPES, List.of());
        DeliveriesSectionWriter.Plan plan = plan(List.of(ok, noRoom), null);
        writer.writeUnit(ctx, plan, 0);
        writer.writeUnit(ctx, plan, 1);
        var cp = writer.checkpoints(ctx, plan).stream()
                .filter(c -> c.code().equals(DeliveriesSectionWriter.CHECKPOINT_PLANNED_POSITIONS)).findFirst()
                .orElseThrow();
        assertThat(cp.passed()).isEqualTo(1);
        assertThat(cp.total()).isEqualTo(2);
    }

    // ------------------------------------------------------------------ delete

    @Test
    void importedSlotPositionsAreDeletedAndEditedOnesKept() {
        LocalDateTime finished = LocalDateTime.of(2026, 1, 10, 12, 0);
        // a slot position has no planned material and no request
        List<TaggedRow> positions = List.of(new TaggedRow(1L, 7L, finished.minusMinutes(3), null, null),
                new TaggedRow(2L, 7L, finished.plusMinutes(3), null, null));
        List<DeleteUnit> done = new java.util.ArrayList<>();
        DeletePlan plan = DeliveriesSectionWriter.planDelete(positions, List.of(), List.of(), id -> finished, u -> {
            done.add(u);
            return UnitOutcome.SUCCEEDED;
        });
        assertThat(plan.toDelete()).isEqualTo(1);
        plan.deleteUnit().apply(0);
        assertThat(done).containsExactly(new DeleteUnit(DeliveriesSectionWriter.ENTITY_POSITION, 1L));
        assertThat(plan.kept()).isEqualTo(1);
    }
}
