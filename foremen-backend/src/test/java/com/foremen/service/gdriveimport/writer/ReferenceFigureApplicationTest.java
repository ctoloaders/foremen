package com.foremen.service.gdriveimport.writer;

import static org.assertj.core.api.Assertions.assertThat;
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
import com.foremen.dao.RoomDao;
import com.foremen.dao.RoomTypeDao;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.model.DecisionEntity;
import com.foremen.dao.model.DecisionStatus;
import com.foremen.dao.model.RoomEntity;
import com.foremen.service.RoomService;
import com.foremen.service.gdriveimport.decision.DecisionCandidates;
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
import com.foremen.service.gdriveimport.report.ReportCodes;
import com.foremen.service.gdriveimport.roomtype.RoomTypeDetector;
import com.foremen.service.gdriveimport.section.ParseCache;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionProgress;
import com.foremen.service.gdriveimport.section.SectionWriter.Checkpoint;
import com.foremen.service.gdriveimport.validate.ValidationResult;
import com.foremen.service.gdriveimport.validate.ValidationStatus;

/**
 * FOR-05-04c task 21.7 (Requirements 25.5, 25.10, 25.11) - the chosen area is the expected value of
 * {@code floorAreaMatches} without changing any room; the covered validator results become
 * {@code decidedByUser}.
 */
class ReferenceFigureApplicationTest {

    private static final long JOB = 7L;

    private final GdriveImportDecisionService decisions = mock(GdriveImportDecisionService.class);
    private final GdriveImportProperties properties = mock(GdriveImportProperties.class);
    private final PlatformTransactionManager txm = mock(PlatformTransactionManager.class);
    private final RoomDao roomDao = mock(RoomDao.class);

    ReferenceFigureApplicationTest() {
        when(properties.toleranceMoney()).thenReturn(new BigDecimal("1.00"));
        when(properties.toleranceMoneyMinor()).thenReturn(new BigDecimal("10.00"));
        when(properties.toleranceQuantity()).thenReturn(new BigDecimal("0.01"));
        when(properties.toleranceQuantityMinor()).thenReturn(new BigDecimal("0.10"));
        when(txm.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    }

    private static DecisionEntity resolved(String code, String chosen, BigDecimal value) {
        DecisionEntity d = new DecisionEntity();
        d.setDecisionCode(code);
        d.setStatus(DecisionStatus.RESOLVED);
        d.setChosenCode(chosen);
        d.setChosenValue(value);
        return d;
    }

    private static ParseResult wymiaryResult(BigDecimal sheetTotal) {
        RoomMetrics area = new RoomMetrics(new BigDecimal("12.00"), null, null, null, null, null, null, null,
                null, null, null, null, null, null);
        RoomMetrics sheet = new RoomMetrics(sheetTotal, null, null, null, null, null, null, null,
                null, null, null, null, null, null);
        return new ParseResult(ParseGroup.WYMIARY, 1, true,
                new WymiaryData(List.of(new Room("Kuchnia", "Kuchnia", "B", 3, area)), sheet, List.of(), List.of()),
                List.of());
    }

    private RoomsSectionWriter roomsWriter() {
        RoomTypeDao roomTypeDao = mock(RoomTypeDao.class);
        when(roomTypeDao.findAll()).thenReturn(List.of());
        return new RoomsSectionWriter(mock(RoomService.class), roomDao, roomTypeDao, properties,
                mock(GdriveImportJobDao.class), mock(jakarta.persistence.EntityManager.class), txm,
                mock(RoomTypeDetector.class), decisions);
    }

    private static SectionContext context(ParseGroup group, ParseOutcome outcome) {
        return new SectionContext(JOB, 1L, 2L, null, ParseCache.ofOutcomes(g -> g == group ? outcome : null),
                new SectionProgress(s -> { }, 20), new ImportReportBuilder(), () -> false);
    }

    private static Checkpoint floorArea(List<Checkpoint> all) {
        return all.stream().filter(c -> RoomsSectionWriter.CHECKPOINT_FLOOR_AREA.equals(c.code())).findFirst()
                .orElseThrow();
    }

    @Test
    void chosenAreaIsExpectedOfFloorAreaMatchesAndTheDifferenceIsReportedNotFitted() {
        DecisionRequest request = new DecisionRequest(DecisionCandidates.FLOOR_AREA, "WYMIARY", Map.of());
        when(decisions.resolvedFor(JOB, DecisionCandidates.FLOOR_AREA)).thenReturn(Optional.of(
                resolved(DecisionCandidates.FLOOR_AREA, DecisionCandidates.WYMIARY_SHEET_TOTAL,
                        new BigDecimal("15.00"))));
        ParseOutcome outcome = new ParseOutcome(wymiaryResult(new BigDecimal("15.00")), ParseOutcome.SCRIPT,
                List.of(), List.of(), true, null, Optional.of(request));
        SectionContext ctx = context(ParseGroup.WYMIARY, outcome);
        RoomEntity written = new RoomEntity();
        written.setAiImported(true);
        written.setFloorArea(new BigDecimal("12.00"));
        when(roomDao.findByProjectId(1L)).thenReturn(List.of(written));

        RoomsSectionWriter writer = roomsWriter();
        RoomsSectionWriter.Plan plan = writer.parse(ctx);
        Checkpoint cp = floorArea(writer.checkpoints(ctx, plan));

        assertThat(cp.result()).isEqualTo("WARNED");
        assertThat((BigDecimal) cp.params().get("expected")).isEqualByComparingTo("15.00");
        assertThat((BigDecimal) cp.params().get("actual")).isEqualByComparingTo("12.00");
        assertThat((BigDecimal) cp.params().get("difference")).isEqualByComparingTo("-3.00");
        assertThat(written.getFloorArea()).isEqualByComparingTo("12.00");
        Map<String, Object> entries = ctx.report().build().toMap();
        assertThat(entries.toString()).contains(ReportCodes.FLOOR_AREA_DECIDED).contains("chosenCode");
    }

    @Test
    void withoutADecisionTheDeclaredTotalStaysTheExpectedValueAndNoDecidedEntryIsWritten() {
        ParseOutcome outcome = new ParseOutcome(wymiaryResult(new BigDecimal("15.00")), ParseOutcome.SCRIPT,
                List.of(), List.of(), true, null, Optional.empty());
        SectionContext ctx = context(ParseGroup.WYMIARY, outcome);
        RoomEntity written = new RoomEntity();
        written.setAiImported(true);
        written.setFloorArea(new BigDecimal("12.00"));
        when(roomDao.findByProjectId(1L)).thenReturn(List.of(written));

        RoomsSectionWriter writer = roomsWriter();
        Checkpoint cp = floorArea(writer.checkpoints(ctx, writer.parse(ctx)));

        assertThat((BigDecimal) cp.params().get("expected")).isEqualByComparingTo("15.00");
        assertThat(ctx.report().build().toMap().toString()).doesNotContain(ReportCodes.FLOOR_AREA_DECIDED);
    }

    @Test
    void coveredValidatorResultIsRecordedAsDecidedByUserOnlyWhenADecisionExists() {
        ValidationResult mismatch = new ValidationResult("ofertaVsSumaTotal", ValidationStatus.FAIL, "mismatch",
                List.of(new ValidationResult.Mismatch("total", new BigDecimal("1000"), new BigDecimal("900"), 3)));
        ParseResult oferta = new ParseResult(ParseGroup.OFERTA, 1, true,
                new OfertaData("p", new BigDecimal("1000.00"), null, null, null, List.of(), List.of(), List.of()),
                List.of());
        ParseOutcome outcome = new ParseOutcome(oferta, ParseOutcome.SCRIPT, List.of(mismatch), List.of(), true,
                null, Optional.empty());

        SectionContext plain = context(ParseGroup.OFERTA, outcome);
        plain.parseOwn(ParseGroup.OFERTA);
        assertThat(plain.report().build().toMap().toString()).contains("FAIL").doesNotContain("decidedByUser");

        SectionContext decided = context(ParseGroup.OFERTA, outcome);
        decided.decided(DecisionCandidates.ESTIMATE_TOTAL, "SUMA_NETTO");
        decided.parseOwn(ParseGroup.OFERTA);
        assertThat(decided.report().build().toMap().toString()).contains("WARN").contains("decidedByUser")
                .contains("SUMA_NETTO");
    }
}
