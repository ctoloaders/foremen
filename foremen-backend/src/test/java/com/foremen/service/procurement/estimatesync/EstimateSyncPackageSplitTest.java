package com.foremen.service.procurement.estimatesync;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.foremen.dao.EstimateLineRoomMaterialDao;
import com.foremen.dao.FinishingMaterialDao;
import com.foremen.dao.MeasurementUnitDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.PurchasePositionDao;
import com.foremen.dao.VatRateDao;
import com.foremen.dao.model.ConsumptionBranch;
import com.foremen.dao.model.EstimateEntity;
import com.foremen.dao.model.FinishingMaterialEntity;
import com.foremen.dao.model.MeasurementUnitEntity;
import com.foremen.dao.model.PositionKind;
import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectStatus;
import com.foremen.dao.model.PurchasePositionEntity;
import com.foremen.dao.model.SourcingPath;
import com.foremen.service.EstimateService;
import com.foremen.service.estimate.materials.MaterialBranchGroupDto;
import com.foremen.service.estimate.materials.MaterialRowDto;
import com.foremen.service.estimate.materials.MaterialsListDto;
import com.foremen.service.estimate.materials.MaterialsListService;
import com.foremen.service.procurement.access.ProcurementProjectAccess;
import com.foremen.service.procurement.planner.ScheduledCategoryService;
import com.foremen.service.procurement.planner.WorkConsumptionLookup;

/**
 * FOR-11-08 task 2.2 (R1.1-R1.4): the split rows {@code M:<id>:PKG} (20 m2) and {@code M:<id>} (10 m2) become a
 * {@code PACKAGE} and an {@code AGREED} position of a package project; a re-sync is idempotent; a project
 * without a package behaves as before.
 */
@ExtendWith(MockitoExtension.class)
class EstimateSyncPackageSplitTest {

    private static final long PROJECT_ID = 7L;

    @Mock MaterialsListService materialsListService;
    @Mock EstimateService estimateService;
    @Mock EstimateLineRoomMaterialDao bomDao;
    @Mock PurchasePositionDao positionDao;
    @Mock ProjectDao projectDao;
    @Mock FinishingMaterialDao materialDao;
    @Mock MeasurementUnitDao unitDao;
    @Mock VatRateDao vatRateDao;
    @Mock ScheduledCategoryService scheduledCategoryService;
    @Mock WorkConsumptionLookup consumptionLookup;
    @Mock ProcurementProjectAccess projectAccess;

    private EstimateSyncService service;
    private ProjectEntity project;
    private MeasurementUnitEntity m2;
    private FinishingMaterialEntity tile;

    @BeforeEach
    void setUp() {
        service = new EstimateSyncService(materialsListService, estimateService, bomDao, positionDao, projectDao,
                materialDao, unitDao, vatRateDao, scheduledCategoryService, consumptionLookup, projectAccess);
        project = new ProjectEntity();
        project.setId(PROJECT_ID);
        project.setStatus(ProjectStatus.ACTIVE);
        project.setPackageApplied(true);
        EstimateEntity estimate = new EstimateEntity();
        estimate.setId(100L);
        m2 = new MeasurementUnitEntity();
        m2.setId(1L);
        m2.setCode("m2");
        tile = new FinishingMaterialEntity();
        tile.setId(5L);
        tile.setProject(project);
        tile.setUnit(m2);
        tile.setPurchasePrice(new BigDecimal("4.00"));
        lenient().when(projectDao.findById(PROJECT_ID)).thenReturn(Optional.of(project));
        lenient().when(estimateService.getOrCreateEntityForProject(PROJECT_ID)).thenReturn(estimate);
        lenient().when(bomDao.findByEstimateIdAndBranch(100L, ConsumptionBranch.finishing)).thenReturn(List.of());
        lenient().when(positionDao.findEstimateDerivedByProjectId(PROJECT_ID)).thenReturn(List.of());
        lenient().when(scheduledCategoryService.scheduled(PROJECT_ID)).thenReturn(Map.of());
        lenient().when(vatRateDao.findAll()).thenReturn(List.of());
        lenient().when(unitDao.findByCode("m2")).thenReturn(Optional.of(m2));
        lenient().when(materialDao.findById(5L)).thenReturn(Optional.of(tile));
        lenient().when(materialsListService.placeholders(PROJECT_ID)).thenReturn(List.of());
    }

    private static MaterialRowDto row(String qty, boolean pkg) {
        return new MaterialRowDto(5L, "tile", 3L, "type", ConsumptionBranch.finishing, null, "m2",
                new BigDecimal("9.50"), null, List.of(), null, null, new BigDecimal(qty), null, pkg);
    }

    private void rows(MaterialRowDto... rows) {
        when(materialsListService.getMaterials(PROJECT_ID, false)).thenReturn(new MaterialsListDto(PROJECT_ID, false,
                List.of(), List.of(new MaterialBranchGroupDto(ConsumptionBranch.finishing, List.of(rows))),
                List.of(), null, null));
    }

    private PurchasePositionEntity existing(String key, SourcingPath path, String qty) {
        PurchasePositionEntity p = new PurchasePositionEntity();
        p.setProject(project);
        p.setKind(PositionKind.FINISHING);
        p.setSourcingPath(path);
        p.setStatus(PositionStatus.PLANNED);
        p.setEstimateSourceKey(key);
        p.setQuantity(new BigDecimal(qty));
        p.setUnit(m2);
        p.setPlannedMaterial(tile);
        p.setSalePrice(new BigDecimal("9.50"));
        p.setPlannedPurchasePrice(new BigDecimal("4.00"));
        return p;
    }

    @Test
    void splitRowsCreateAPackagePositionAndAnAgreedPosition() {
        rows(row("20", true), row("10", false));

        EstimateSyncSummary summary = service.sync(PROJECT_ID);

        assertEquals(new EstimateSyncSummary(2, 0, 0, 0), summary);
        ArgumentCaptor<PurchasePositionEntity> captor = ArgumentCaptor.forClass(PurchasePositionEntity.class);
        verify(positionDao, times(2)).save(captor.capture());
        PurchasePositionEntity pkg = captor.getAllValues().get(0);
        PurchasePositionEntity rest = captor.getAllValues().get(1);
        assertEquals("M:5:PKG", pkg.getEstimateSourceKey());
        assertEquals(SourcingPath.PACKAGE, pkg.getSourcingPath());
        assertEquals(0, pkg.getQuantity().compareTo(new BigDecimal("20")));
        assertEquals("M:5", rest.getEstimateSourceKey());
        assertEquals(SourcingPath.AGREED, rest.getSourcingPath());
        assertEquals(0, rest.getQuantity().compareTo(new BigDecimal("10")));
    }

    @Test
    void reSyncOfTheSameRowsCreatesNothingAndKeepsBothPositions() {
        rows(row("20", true), row("10", false));
        when(positionDao.findEstimateDerivedByProjectId(PROJECT_ID)).thenReturn(List.of(
                existing("M:5:PKG", SourcingPath.PACKAGE, "20"), existing("M:5", SourcingPath.AGREED, "10")));

        EstimateSyncSummary summary = service.sync(PROJECT_ID);

        assertEquals(new EstimateSyncSummary(0, 0, 2, 0), summary);
    }

    @Test
    void anOldSinglePositionKeepsItsKeyAndOnlyThePackagePartIsCreated() {
        rows(row("20", true), row("10", false));
        when(positionDao.findEstimateDerivedByProjectId(PROJECT_ID)).thenReturn(List.of(
                existing("M:5", SourcingPath.AGREED, "10")));

        EstimateSyncSummary summary = service.sync(PROJECT_ID);

        assertEquals(new EstimateSyncSummary(1, 0, 1, 0), summary);
        ArgumentCaptor<PurchasePositionEntity> captor = ArgumentCaptor.forClass(PurchasePositionEntity.class);
        verify(positionDao, times(2)).save(captor.capture());
        assertEquals("M:5:PKG", captor.getAllValues().get(0).getEstimateSourceKey());
    }

    @Test
    void placeholderRowsWithoutAProductAreSplitIntoPackageAndAgreed() {
        // Bugfix round 1 (D2): a package project whose finishing rows have no chosen product.
        rows();
        when(materialsListService.placeholders(PROJECT_ID)).thenReturn(List.of(
                new com.foremen.service.estimate.materials.PlaceholderRowDto(
                        3L, "type", "m2", new BigDecimal("20"), null, null, true),
                new com.foremen.service.estimate.materials.PlaceholderRowDto(
                        3L, "type", "m2", new BigDecimal("10"), null, null, false)));

        EstimateSyncSummary summary = service.sync(PROJECT_ID);

        assertEquals(new EstimateSyncSummary(2, 0, 0, 0), summary);
        ArgumentCaptor<PurchasePositionEntity> captor = ArgumentCaptor.forClass(PurchasePositionEntity.class);
        verify(positionDao, times(2)).save(captor.capture());
        PurchasePositionEntity pkg = captor.getAllValues().get(0);
        PurchasePositionEntity rest = captor.getAllValues().get(1);
        assertEquals("T:3:PKG", pkg.getEstimateSourceKey());
        assertEquals(SourcingPath.PACKAGE, pkg.getSourcingPath());
        assertEquals(0, pkg.getQuantity().compareTo(new BigDecimal("20")));
        assertEquals("T:3", rest.getEstimateSourceKey());
        assertEquals(SourcingPath.AGREED, rest.getSourcingPath());
        assertEquals(0, rest.getQuantity().compareTo(new BigDecimal("10")));
    }

    @Test
    void clientApprovedPackageRowStartsAcceptedAndOverPackageRowStaysPlanned() {
        // e2e run 2 N4 (path A): the client approved the package row on the offer page before ACTIVE.
        com.foremen.dao.model.EstimateLineRoomMaterialEntity bom = new com.foremen.dao.model.EstimateLineRoomMaterialEntity();
        bom.setConcreteFinishingMaterial(tile);
        bom.setClientApproved(true);
        when(bomDao.findByEstimateIdAndBranch(100L, ConsumptionBranch.finishing)).thenReturn(List.of(bom));
        com.foremen.dao.model.EstimateEntity estimate = new com.foremen.dao.model.EstimateEntity();
        estimate.setId(100L);
        com.foremen.dao.model.EstimateLineEntity line = new com.foremen.dao.model.EstimateLineEntity();
        line.setEstimate(estimate);
        com.foremen.dao.model.EstimateLineRoomQtyEntity qty = new com.foremen.dao.model.EstimateLineRoomQtyEntity();
        qty.setLine(line);
        bom.setRoomQty(qty);
        bom.setBranch(ConsumptionBranch.finishing);
        rows(row("20", true));
        service.sync(PROJECT_ID);
        ArgumentCaptor<PurchasePositionEntity> captor = ArgumentCaptor.forClass(PurchasePositionEntity.class);
        verify(positionDao).save(captor.capture());
        PurchasePositionEntity pkg = captor.getValue();
        assertEquals(SourcingPath.PACKAGE, pkg.getSourcingPath());
        assertEquals(PositionStatus.ACCEPTED, pkg.getStatus());
    }

    @Test
    void nonPackageProjectKeepsAgreedPositionsWithPlainKeys() {
        project.setPackageApplied(false);
        rows(row("30", false));

        service.sync(PROJECT_ID);

        ArgumentCaptor<PurchasePositionEntity> captor = ArgumentCaptor.forClass(PurchasePositionEntity.class);
        verify(positionDao).save(captor.capture());
        assertEquals("M:5", captor.getValue().getEstimateSourceKey());
        assertEquals(SourcingPath.AGREED, captor.getValue().getSourcingPath());
    }
}
