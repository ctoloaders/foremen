package com.foremen.service.procurement.position;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import com.foremen.dao.MeasurementUnitDao;
import com.foremen.dao.model.ConsumptionBasis;
import com.foremen.dao.model.ConsumptionBranch;
import com.foremen.dao.model.EstimateEntity;
import com.foremen.dao.model.MeasurementUnitEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.EstimateService;
import com.foremen.service.PurchasePositionService;
import com.foremen.service.estimate.matrix.CellDto;
import com.foremen.service.estimate.matrix.EstimateMatrixAssembler;
import com.foremen.service.estimate.matrix.EstimateMatrixDto;
import com.foremen.service.estimate.matrix.EstimateMatrixRoomDto;
import com.foremen.service.estimate.matrix.FillState;
import com.foremen.service.estimate.matrix.MaterialLineDto;
import com.foremen.service.estimate.matrix.WorkRowDto;
import com.foremen.service.estimate.matrix.WorkTypeGroupDto;
import com.foremen.service.procurement.planner.ScheduledCategoryService;
import com.foremen.service.procurement.planner.WorkCategoryResolver.Scheduled;

/**
 * FOR-11-07b (R25.3 to R25.5): the "Create purchase" source tree is derived from the estimate matrix.
 * Validates: Requirements 25.3, 25.4, 25.5, 25.9
 */
@ExtendWith(MockitoExtension.class)
class PurchaseSourceTreeServiceTest {

    private static final long PROJECT_ID = 2L;

    @Mock PurchasePositionService positionService;
    @Mock EstimateService estimateService;
    @Mock EstimateMatrixAssembler matrixAssembler;
    @Mock ScheduledCategoryService scheduledCategoryService;
    @Mock MeasurementUnitDao unitDao;
    @InjectMocks PurchaseSourceTreeService service;

    @Test
    void keepsAssignedCellsAndFinishingRowsWithGroupNeedDate() {
        EstimateEntity estimate = new EstimateEntity();
        when(estimateService.getOrCreateEntityForProject(PROJECT_ID)).thenReturn(estimate);
        MaterialLineDto typeOnly = line(11L, ConsumptionBranch.finishing, 5L, "Panele", null, null, "m2", "12.5");
        MaterialLineDto concrete = line(12L, ConsumptionBranch.finishing, 6L, "Klej", 90L, "Klej X", "kg", "3");
        MaterialLineDto construction = line(13L, ConsumptionBranch.construction, 7L, "Cement", null, null, "kg", "1");
        CellDto assigned = cell(100L, 1L, true, List.of(typeOnly, concrete, construction));
        CellDto unassigned = cell(100L, 2L, false, List.of());
        WorkRowDto work = new WorkRowDto(100L, "Układanie paneli", List.of(), List.of(assigned, unassigned),
                null, null, "m2", "m²", null, null, "03.01");
        WorkRowDto idle = new WorkRowDto(101L, "Idle", List.of(), List.of(cell(101L, 1L, false, List.of())),
                null, null, "m2", "m²", null, null, "03.02");
        WorkTypeGroupDto floors = new WorkTypeGroupDto(30L, "Podłogi", List.of(work, idle), null, null, null);
        WorkTypeGroupDto empty = new WorkTypeGroupDto(40L, "Puste", List.of(idle), null, null, null);
        EstimateMatrixDto matrix = new EstimateMatrixDto(PROJECT_ID, false,
                List.of(new EstimateMatrixRoomDto(1L, " ", 9L, "Salon"), new EstimateMatrixRoomDto(2L, "Kuchnia", 9L, "K")),
                List.of(floors, empty), null, null, null, null, null);
        when(matrixAssembler.assemble(estimate, PROJECT_ID, false)).thenReturn(matrix);
        LocalDate start = LocalDate.of(2026, 7, 1);
        when(scheduledCategoryService.scheduled(PROJECT_ID)).thenReturn(Map.of(30L, new Scheduled(30L, "Podłogi", start)));
        MeasurementUnitEntity m2 = new MeasurementUnitEntity();
        m2.setId(4L);
        m2.setNamePL("m²");
        m2.setNameRU("м²");
        when(unitDao.findByCode("m2")).thenReturn(Optional.of(m2));
        when(unitDao.findByCode("kg")).thenReturn(Optional.empty());

        PurchaseSourceTreeDto tree = service.tree(PROJECT_ID);

        verify(positionService).requireProjectAccess(PROJECT_ID);
        assertEquals(1, tree.groups().size());
        PurchaseSourceTreeDto.Group group = tree.groups().get(0);
        assertEquals(start, group.needByDate());
        assertEquals(1, group.works().size());
        assertEquals("03.01", group.works().get(0).code());
        List<PurchaseSourceTreeDto.Room> rooms = group.works().get(0).rooms();
        assertEquals(1, rooms.size());
        assertEquals("Salon", rooms.get(0).name());
        List<PurchaseSourceTreeDto.Consumption> rows = rooms.get(0).materials();
        assertEquals(2, rows.size());
        assertEquals(11L, rows.get(0).estimateReferenceId());
        assertNull(rows.get(0).materialId());
        assertEquals(4L, rows.get(0).unitId());
        assertEquals(new BigDecimal("12.5"), rows.get(0).quantity());
        assertEquals(90L, rows.get(1).materialId());
        assertNull(rows.get(1).unitId());
        assertEquals("kg", rows.get(1).unitName());
    }

    @Test
    void deniedProjectIsNotAssembled() {
        doThrow(new ForemenApiException(HttpStatus.NOT_FOUND, "error.entity.not.found", PROJECT_ID))
                .when(positionService).requireProjectAccess(PROJECT_ID);
        assertThrows(ForemenApiException.class, () -> service.tree(PROJECT_ID));
        verify(matrixAssembler, org.mockito.Mockito.never()).assemble(any(), anyLong(), anyBoolean());
    }

    private static CellDto cell(Long work, Long room, boolean assigned, List<MaterialLineDto> materials) {
        return new CellDto(work, room, assigned, BigDecimal.TEN, null, null, false, false, BigDecimal.ZERO,
                materials, null, FillState.placeholder, BigDecimal.ZERO);
    }

    private static MaterialLineDto line(Long id, ConsumptionBranch branch, Long typeId, String typeName,
                                        Long materialId, String materialName, String unit, String qty) {
        return new MaterialLineDto(id, branch, typeId, typeName, BigDecimal.ONE, null, null, materialId,
                materialName, null, unit, new BigDecimal(qty), false, ConsumptionBasis.PER_UNIT, false, null, false);
    }
}
