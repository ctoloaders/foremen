package com.foremen.service.procurement.position;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.dao.MeasurementUnitDao;
import com.foremen.dao.model.ConsumptionBranch;
import com.foremen.dao.model.EstimateEntity;
import com.foremen.dao.model.MeasurementUnitEntity;
import com.foremen.service.EstimateService;
import com.foremen.service.PurchasePositionService;
import com.foremen.service.estimate.matrix.CellDto;
import com.foremen.service.estimate.matrix.EstimateMatrixAssembler;
import com.foremen.service.estimate.matrix.EstimateMatrixDto;
import com.foremen.service.estimate.matrix.EstimateMatrixRoomDto;
import com.foremen.service.estimate.matrix.MaterialLineDto;
import com.foremen.service.estimate.matrix.WorkRowDto;
import com.foremen.service.estimate.matrix.WorkTypeGroupDto;
import com.foremen.service.procurement.planner.ScheduledCategoryService;
import com.foremen.service.procurement.planner.WorkCategoryResolver.Scheduled;

import lombok.RequiredArgsConstructor;

/**
 * FOR-11-07b (R25.3 to R25.5): builds the read-only source tree of the "Create purchase" dialog from
 * the project's estimate matrix. Only works assigned to at least one room are listed; a room lists the
 * finishing consumption rows of that cell (construction rows are skipped). The group need date is the
 * scheduled start of the work category, the same value the planner suggests for a position.
 */
@Service
@RequiredArgsConstructor
public class PurchaseSourceTreeService {

    private final PurchasePositionService positionService;
    private final EstimateService estimateService;
    private final EstimateMatrixAssembler matrixAssembler;
    private final ScheduledCategoryService scheduledCategoryService;
    private final MeasurementUnitDao unitDao;

    @Transactional(readOnly = true)
    public PurchaseSourceTreeDto tree(Long projectId) {
        positionService.requireProjectAccess(projectId);
        boolean ru = isRussian();
        EstimateEntity estimate = estimateService.getOrCreateEntityForProject(projectId);
        EstimateMatrixDto matrix = matrixAssembler.assemble(estimate, projectId, false);
        Map<Long, Scheduled> scheduled = scheduledCategoryService.scheduled(projectId);
        Map<Long, String> roomNames = new HashMap<>();
        if (matrix.rooms() != null) {
            for (EstimateMatrixRoomDto room : matrix.rooms()) {
                String label = room.label();
                roomNames.put(room.id(), label != null && !label.isBlank() ? label : room.roomTypeName());
            }
        }
        Map<String, Optional<MeasurementUnitEntity>> units = new HashMap<>();
        List<PurchaseSourceTreeDto.Group> groups = new ArrayList<>();
        for (WorkTypeGroupDto group : matrix.groups() == null ? List.<WorkTypeGroupDto>of() : matrix.groups()) {
            List<PurchaseSourceTreeDto.Work> works = new ArrayList<>();
            for (WorkRowDto row : group.rows() == null ? List.<WorkRowDto>of() : group.rows()) {
                List<PurchaseSourceTreeDto.Room> rooms = new ArrayList<>();
                for (CellDto cell : row.cells() == null ? List.<CellDto>of() : row.cells()) {
                    if (cell == null || !cell.assigned()) {
                        continue;
                    }
                    rooms.add(new PurchaseSourceTreeDto.Room(cell.roomId(), roomNames.get(cell.roomId()),
                            cell.volume(), consumptions(cell, units, ru)));
                }
                if (!rooms.isEmpty()) {
                    works.add(new PurchaseSourceTreeDto.Work(row.workItemId(), row.workItemCode(),
                            row.workItemName(), row.unitName(), rooms));
                }
            }
            if (works.isEmpty()) {
                continue;
            }
            Scheduled hit = group.workCategoryId() == null ? null : scheduled.get(group.workCategoryId());
            groups.add(new PurchaseSourceTreeDto.Group(group.workCategoryId(), group.workCategoryName(),
                    hit == null ? null : hit.startDate(), works));
        }
        return new PurchaseSourceTreeDto(projectId, groups);
    }

    private List<PurchaseSourceTreeDto.Consumption> consumptions(
            CellDto cell, Map<String, Optional<MeasurementUnitEntity>> units, boolean ru) {
        List<PurchaseSourceTreeDto.Consumption> result = new ArrayList<>();
        if (cell.materials() == null) {
            return result;
        }
        for (MaterialLineDto line : cell.materials()) {
            if (line == null || line.branch() != ConsumptionBranch.finishing
                    || (line.typeId() == null && line.concreteMaterialId() == null)) {
                continue;
            }
            MeasurementUnitEntity unit = line.normUnit() == null ? null
                    : units.computeIfAbsent(line.normUnit(), unitDao::findByCode).orElse(null);
            BigDecimal qty = line.quantity();
            result.add(new PurchaseSourceTreeDto.Consumption(line.id(), line.typeId(), line.typeName(),
                    line.concreteMaterialId(), line.concreteMaterialName(), qty,
                    unit == null ? null : unit.getId(),
                    unit == null ? line.normUnit() : ru ? unit.getNameRU() : unit.getNamePL()));
        }
        return result;
    }

    private static boolean isRussian() {
        Locale locale = LocaleContextHolder.getLocale();
        return locale != null && "ru".equalsIgnoreCase(locale.getLanguage());
    }
}
