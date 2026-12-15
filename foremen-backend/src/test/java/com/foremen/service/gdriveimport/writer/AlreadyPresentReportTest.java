package com.foremen.service.gdriveimport.writer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.dao.DeliveryCategoryDao;
import com.foremen.dao.EstimateDao;
import com.foremen.dao.EstimateLineDao;
import com.foremen.dao.FinishingMaterialDao;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.GdriveImportSectionDao;
import com.foremen.dao.MeasurementUnitDao;
import com.foremen.dao.PurchasePositionDao;
import com.foremen.dao.PurchaseRequestDao;
import com.foremen.dao.RoomDao;
import com.foremen.dao.WorkItemDao;
import com.foremen.service.ProjectMaterialService;
import com.foremen.service.PurchasePositionService;
import com.foremen.service.PurchaseRequestService;
import com.foremen.service.estimate.CellMetaOverlay;
import com.foremen.service.estimate.EstimateAssignmentService;
import com.foremen.service.gdriveimport.parse.ParseModel.Annex;
import com.foremen.service.gdriveimport.parse.ParseModel.DeliveryRow;
import com.foremen.service.gdriveimport.parse.ParseModel.OfertaLine;
import com.foremen.service.gdriveimport.report.ImportReportBuilder;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionProgress;
import com.foremen.service.gdriveimport.section.UnitOutcome;
import com.foremen.service.gdriveimport.writer.WorkMatcher.CatalogWork;

import jakarta.persistence.EntityManager;

/**
 * FOR-05-04c task 10.11 (Requirements 17.2, 17.3, 17.4) - a natural-key match is skipped and reported as
 * {@code alreadyPresent} by the writers whose whole {@code writeUnit} runs without a database (Estimate,
 * Deliveries), and the report entry of the writers whose skip sits deep in the write path (Annex, Schedule,
 * WorkReports).
 */
class AlreadyPresentReportTest {

    private final ImportReportBuilder report = new ImportReportBuilder();
    private final SectionContext ctx = new SectionContext(7L, 1L, 2L, null, null,
            new SectionProgress(s -> { }, 20), report, () -> false);

    private List<Map<String, Object>> entries() {
        return report.build().lists().get("alreadyPresent");
    }

    @Test
    void estimateLineWhoseWorkItemIsAlreadyEstimatedIsSkippedAndReported() {
        EstimateLineDao lineDao = mock(EstimateLineDao.class);
        EstimateAssignmentService assignment = mock(EstimateAssignmentService.class);
        EstimateSectionWriter writer = new EstimateSectionWriter(assignment, mock(CellMetaOverlay.class),
                mock(EstimateDao.class), lineDao, mock(GdriveImportJobDao.class),
                mock(GdriveImportSectionDao.class), mock(RoomDao.class), mock(WorkItemDao.class),
                mock(GdriveImportProperties.class), mock(PlatformTransactionManager.class));
        OfertaLine line = new OfertaLine("1.08", 1, "Wyburzenie", "Разбитие", "m2", BigDecimal.TEN,
                BigDecimal.ONE, BigDecimal.TEN, null, null, null, null, null, null, null, null, null, null,
                Map.of(), 12);
        var plan = new EstimateSectionWriter.Plan(null, List.of(line), List.of(),
                new WorkMatcher(List.of(new CatalogWork(5L, "1.08", "Wyburzenie", "Разбитие"))));
        plan.existing = new NaturalKeyIndexes.Estimate(List.of(5L));

        assertEquals(UnitOutcome.SKIPPED, writer.writeUnit(ctx, plan, 0));

        assertEquals(1, plan.alreadyPresent);
        assertEquals(12, entries().get(0).get("row"));
        verifyNoInteractions(assignment, lineDao);
    }

    @Test
    void deliveryRowWhoseNaturalKeyExistsIsSkippedAndReported() {
        PurchaseRequestService requestService = mock(PurchaseRequestService.class);
        PurchasePositionService positionService = mock(PurchasePositionService.class);
        DeliveriesSectionWriter writer = new DeliveriesSectionWriter(requestService, positionService,
                mock(ProjectMaterialService.class), mock(MeasurementUnitDao.class),
                mock(DeliveryCategoryDao.class), mock(EntityManager.class), mock(PurchaseRequestDao.class),
                mock(PurchasePositionDao.class), mock(FinishingMaterialDao.class), mock(GdriveImportJobDao.class),
                mock(GdriveImportSectionDao.class), mock(PlatformTransactionManager.class));
        DeliveryRow row = new DeliveryRow("ZAM-1", null, null, null, null, null, "Płytka", null, "M1", null,
                BigDecimal.ONE, null, null, null, null, null, null, null, null, null, 9);
        var item = new DeliveriesSectionWriter.Item(row, "ZAM-1", null, BigDecimal.ONE, true);
        NaturalKeyIndex<DeliveryRow> existing = r -> true;
        var plan = new DeliveriesSectionWriter.Plan(List.of(item), Map.of(), new ConcurrentHashMap<>(), Map.of(),
                null, null, new DeliveriesSectionWriter.Stats(), existing, new AtomicInteger());

        assertEquals(UnitOutcome.SKIPPED, writer.writeUnit(ctx, plan, 0));

        assertEquals(1, plan.alreadyPresent().get());
        assertEquals(9, entries().get(0).get("row"));
        verifyNoInteractions(requestService, positionService);
    }

    @Test
    void annexScheduleAndWorkReportSkipsAreReportedAsAlreadyPresent() {
        AnnexSectionWriter.reportAlreadyPresent(ctx, new Annex(3, LocalDate.of(2026, 1, 1), true, null, List.of()),
                4);
        ScheduleSectionWriter.reportAlreadyPresent(ctx, 5, Map.of("name", "bar"));
        WorkReportsSectionWriter.reportAlreadyPresent(ctx, "Jan", 6, "Jan", "Praca", LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 1, 5));

        assertEquals(3, entries().size());
        assertEquals(AnnexSectionWriter.SHEET, entries().get(0).get("sheet"));
        assertEquals(ScheduleSectionWriter.SHEET, entries().get(1).get("sheet"));
        assertEquals(6, entries().get(2).get("row"));
    }
}
