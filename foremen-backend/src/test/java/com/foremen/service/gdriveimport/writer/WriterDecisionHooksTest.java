package com.foremen.service.gdriveimport.writer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.dao.EstimateDao;
import com.foremen.dao.EstimateLineDao;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.GdriveImportSectionDao;
import com.foremen.dao.RoomDao;
import com.foremen.dao.RoomTypeDao;
import com.foremen.dao.WorkItemDao;
import com.foremen.dao.model.DecisionEntity;
import com.foremen.dao.model.DecisionStatus;
import com.foremen.service.RoomService;
import com.foremen.service.estimate.CellMetaOverlay;
import com.foremen.service.estimate.EstimateAssignmentService;
import com.foremen.service.gdriveimport.decision.DecisionCandidates;
import com.foremen.service.gdriveimport.decision.DecisionRequiredException;
import com.foremen.service.gdriveimport.decision.GdriveImportDecisionService;
import com.foremen.service.gdriveimport.parse.DecisionRequest;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel.OfertaData;
import com.foremen.service.gdriveimport.parse.ParseModel.Room;
import com.foremen.service.gdriveimport.parse.ParseModel.RoomMetrics;
import com.foremen.service.gdriveimport.parse.ParseModel.WymiaryData;
import com.foremen.service.gdriveimport.parse.ParseOutcome;
import com.foremen.service.gdriveimport.parse.ParseResult;
import com.foremen.service.gdriveimport.report.ImportReportBuilder;
import com.foremen.service.gdriveimport.roomtype.RoomTypeDetector;
import com.foremen.service.gdriveimport.section.ParseCache;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionProgress;

/**
 * FOR-05-04c task 21.4 (Requirements 24.2, 24.9, 24.10, 24.13) - {@code precheck} and {@code parse} of the
 * estimate and rooms writers: a group with a decision request and no resolved decision raises
 * {@link DecisionRequiredException}; a resolved decision is kept in the {@code Plan}.
 */
class WriterDecisionHooksTest {

    private static final long JOB = 7L;

    private final GdriveImportDecisionService decisions = mock(GdriveImportDecisionService.class);
    private final GdriveImportProperties properties = mock(GdriveImportProperties.class);
    private final PlatformTransactionManager txm = mock(PlatformTransactionManager.class);

    WriterDecisionHooksTest() {
        when(properties.toleranceMoney()).thenReturn(new BigDecimal("1.00"));
        when(properties.toleranceMoneyMinor()).thenReturn(new BigDecimal("10.00"));
        when(properties.toleranceQuantity()).thenReturn(new BigDecimal("0.01"));
        when(properties.toleranceQuantityMinor()).thenReturn(new BigDecimal("0.10"));
        when(txm.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    }

    private static SectionContext context(ParseGroup group, ParseResult result, DecisionRequest request) {
        ParseOutcome outcome = new ParseOutcome(result, ParseOutcome.SCRIPT, List.of(), List.of(), true, null,
                Optional.ofNullable(request));
        return new SectionContext(JOB, 1L, 2L, null,
                ParseCache.ofOutcomes(g -> g == group ? outcome : null),
                new SectionProgress(s -> { }, 20), new ImportReportBuilder(), () -> false);
    }

    private static DecisionEntity resolved(String code, String chosen, BigDecimal value) {
        DecisionEntity d = new DecisionEntity();
        d.setDecisionCode(code);
        d.setStatus(DecisionStatus.RESOLVED);
        d.setChosenCode(chosen);
        d.setChosenValue(value);
        return d;
    }

    private EstimateSectionWriter estimateWriter() {
        return new EstimateSectionWriter(mock(EstimateAssignmentService.class), mock(CellMetaOverlay.class),
                mock(EstimateDao.class), mock(EstimateLineDao.class), mock(GdriveImportJobDao.class),
                mock(GdriveImportSectionDao.class), mock(RoomDao.class), mock(WorkItemDao.class), properties, txm,
                decisions);
    }

    private RoomsSectionWriter roomsWriter() {
        RoomTypeDao roomTypeDao = mock(RoomTypeDao.class);
        when(roomTypeDao.findAll()).thenReturn(List.of());
        RoomTypeDetector detector = mock(RoomTypeDetector.class);
        return new RoomsSectionWriter(mock(RoomService.class), mock(RoomDao.class), roomTypeDao, properties,
                mock(GdriveImportJobDao.class), mock(jakarta.persistence.EntityManager.class), txm, detector,
                decisions);
    }

    private static ParseResult ofertaResult() {
        return new ParseResult(ParseGroup.OFERTA, 1, true,
                new OfertaData("p", new BigDecimal("1000.00"), null, null, null, List.of(), List.of(), List.of()),
                List.of());
    }

    private static ParseResult wymiaryResult() {
        RoomMetrics area = new RoomMetrics(new BigDecimal("12.00"), null, null, null, null, null, null, null,
                null, null, null, null, null, null);
        RoomMetrics sheet = new RoomMetrics(new BigDecimal("15.00"), null, null, null, null, null, null, null,
                null, null, null, null, null, null);
        return new ParseResult(ParseGroup.WYMIARY, 1, true,
                new WymiaryData(List.of(new Room("Kuchnia", "Kuchnia", "B", 3, area)), sheet, List.of(), List.of()),
                List.of());
    }

    @Test
    void estimatePrecheckRaisesTheMoneyDecisionWithCandidates() {
        DecisionRequest request = new DecisionRequest(DecisionCandidates.ESTIMATE_TOTAL, "OFERTA", Map.of());
        when(decisions.resolvedFor(JOB, DecisionCandidates.ESTIMATE_TOTAL)).thenReturn(Optional.empty());
        SectionContext ctx = context(ParseGroup.OFERTA, ofertaResult(), request);

        assertThatThrownBy(() -> estimateWriter().precheck(ctx)).isInstanceOfSatisfying(
                DecisionRequiredException.class, e -> {
                    assertThat(e.section()).isEqualTo("ESTIMATE");
                    assertThat(e.unit()).isEqualTo(DecisionCandidates.UNIT_MONEY);
                    assertThat(e.request().code()).isEqualTo(DecisionCandidates.ESTIMATE_TOTAL);
                    assertThat(e.candidates().candidates()).isNotEmpty();
                });
    }

    @Test
    void estimatePrecheckPassesWhenTheDecisionIsResolvedAndParseKeepsTheChosenAmount() {
        DecisionRequest request = new DecisionRequest(DecisionCandidates.ESTIMATE_TOTAL, "OFERTA", Map.of());
        when(decisions.resolvedFor(JOB, DecisionCandidates.ESTIMATE_TOTAL)).thenReturn(Optional.of(
                resolved(DecisionCandidates.ESTIMATE_TOTAL, DecisionCandidates.OFERTA_DECLARED_TOTAL,
                        new BigDecimal("1000.00"))));
        SectionContext ctx = context(ParseGroup.OFERTA, ofertaResult(), request);

        estimateWriter().precheck(ctx); // no exception
        // parse needs the project rooms; none -> SectionFailedException after the decision was read
        assertThatThrownBy(() -> estimateWriter().parse(ctx))
                .hasMessageContaining("noRooms");
        assertThat(ctx.parseMethod()).isEqualTo(ParseOutcome.SCRIPT);
    }

    @Test
    void estimateWithoutADecisionRequestIsUnaffected() {
        SectionContext ctx = context(ParseGroup.OFERTA, ofertaResult(), null);
        estimateWriter().precheck(ctx);
    }

    @Test
    void roomsPrecheckRaisesTheFloorAreaDecision() {
        DecisionRequest request = new DecisionRequest(DecisionCandidates.FLOOR_AREA, "WYMIARY", Map.of());
        when(decisions.resolvedFor(JOB, DecisionCandidates.FLOOR_AREA)).thenReturn(Optional.empty());
        SectionContext ctx = context(ParseGroup.WYMIARY, wymiaryResult(), request);

        assertThatThrownBy(() -> roomsWriter().precheck(ctx)).isInstanceOfSatisfying(
                DecisionRequiredException.class, e -> {
                    assertThat(e.section()).isEqualTo("ROOMS");
                    assertThat(e.unit()).isEqualTo(DecisionCandidates.UNIT_AREA);
                    assertThat(e.candidates().candidates()).hasSize(2);
                    assertThat(e.candidates().recommendedCode()).isEqualTo(DecisionCandidates.WYMIARY_ROOMS_SUM);
                });
    }

    @Test
    void roomsParseKeepsTheChosenArea() {
        DecisionRequest request = new DecisionRequest(DecisionCandidates.FLOOR_AREA, "WYMIARY", Map.of());
        when(decisions.resolvedFor(JOB, DecisionCandidates.FLOOR_AREA)).thenReturn(Optional.of(
                resolved(DecisionCandidates.FLOOR_AREA, DecisionCandidates.WYMIARY_SHEET_TOTAL,
                        new BigDecimal("15.00"))));
        SectionContext ctx = context(ParseGroup.WYMIARY, wymiaryResult(), request);

        RoomsSectionWriter writer = roomsWriter();
        writer.precheck(ctx);
        RoomsSectionWriter.Plan plan = writer.parse(ctx);

        assertThat(plan.referenceArea()).isEqualByComparingTo("15.00");
        assertThat(plan.items()).hasSize(1); // the room itself is unchanged
    }
}
