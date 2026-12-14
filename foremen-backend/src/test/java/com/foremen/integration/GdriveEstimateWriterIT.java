package com.foremen.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.foremen.dao.EstimateDao;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.model.EstimateEntity;
import com.foremen.dao.model.EstimateLineEntity;
import com.foremen.dao.model.EstimateLineRoomQtyEntity;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.GdriveImportStatus;
import com.foremen.service.estimate.CellAiMeta;
import com.foremen.service.gdriveimport.GdriveImportLockGuard;
import com.foremen.service.gdriveimport.ImportContext;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel.OfertaData;
import com.foremen.service.gdriveimport.parse.ParseModel.OfertaLine;
import com.foremen.service.gdriveimport.parse.ParseResult;
import com.foremen.service.gdriveimport.report.ImportReport;
import com.foremen.service.gdriveimport.report.ImportReportBuilder;
import com.foremen.service.gdriveimport.report.ReportCodes;
import com.foremen.service.gdriveimport.script.ScriptRunner;
import com.foremen.service.gdriveimport.section.ParseCache;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionProgress;
import com.foremen.service.gdriveimport.section.SectionWriter;
import com.foremen.service.gdriveimport.section.UnitOutcome;
import com.foremen.service.gdriveimport.writer.EstimateSectionWriter;
import com.foremen.service.gdriveimport.writer.RoomsSectionWriter;

/**
 * FOR-05-04b task 4.3 - the ESTIMATE section writer against the real schema and the seeded work catalog: on the
 * two fixture workbooks (real parser scripts, rooms written by the ROOMS writer first) and on a synthetic
 * {@code Oferta} that holds an unmatched row, a price difference and a row without per-room quantities.
 *
 * <p>The fixtures are trimmed to the first two categories, so their {@code Suma} figure is larger than the sum
 * of the rows they hold. The equation checked is therefore the one of the section: the effective estimate total
 * equals the sum of the row values that were matched, i.e. the parsed rows minus the unmatched value.
 *
 * <p>Repeatability: generator strategy - every test creates its own project and job under the per-instance run id.
 *
 * <p>Validates: Requirements 6.1, 6.2, 6.3, 6.4, 6.5, 7.5
 */
class GdriveEstimateWriterIT extends RoomsAutoimportItBase {

    private static final Path FIXTURES = Path.of("src/test/python/gdrive_import/fixtures");
    private static final BigDecimal CENT = new BigDecimal("0.01");

    @Autowired private ScriptRunner scriptRunner;
    @Autowired private GdriveImportJobDao jobDao;
    @Autowired private GdriveImportLockGuard lockGuard;
    @Autowired private RoomsSectionWriter roomsWriter;
    @Autowired private EstimateSectionWriter estimateWriter;
    @Autowired private EstimateDao estimateDao;

    private record Run(long projectId, long jobId, ImportReportBuilder report, SectionContext ctx) {
    }

    private record Section(List<UnitOutcome> outcomes, List<SectionWriter.Checkpoint> checkpoints,
                           EstimateSectionWriter.Plan plan) {
    }

    private Run start(ParseCache cache) {
        long projectId = createProject("gdrive-4.3");
        long jobId = tx().execute(s -> {
            GdriveImportJobEntity job = new GdriveImportJobEntity();
            job.setProjectId(projectId);
            job.setCreatedById(user("ADMIN").getId());
            job.setFileId("file-" + runId + "-" + projectId);
            job.setFileName("estimate-it.xlsx");
            job.setStatus(GdriveImportStatus.RUNNING);
            return jobDao.save(job).getId();
        });
        ImportReportBuilder report = new ImportReportBuilder();
        SectionContext ctx = new SectionContext(jobId, projectId, user("ADMIN").getId(), null, cache,
                new SectionProgress(s -> { }, 20), report, () -> false);
        return new Run(projectId, jobId, report, ctx);
    }

    private ParseCache fixtureCache(String fixture) {
        Path workbook = FIXTURES.resolve(fixture);
        assumeTrue(Files.exists(workbook), "fixture " + fixture + " is missing (run tools/make_fixtures.py)");
        return new ParseCache(group -> scriptRunner.run(group, workbook));
    }

    private List<UnitOutcome> runRooms(Run run) {
        List<UnitOutcome> outcomes = new ArrayList<>();
        try (GdriveImportLockGuard.Scope ignored = lockGuard.bypass(new ImportContext(run.jobId(), run.projectId()))) {
            RoomsSectionWriter.Plan plan = roomsWriter.parse(run.ctx());
            for (int i = 0; i < roomsWriter.total(plan); i++) {
                outcomes.add(roomsWriter.writeUnit(run.ctx(), plan, i));
            }
        }
        return outcomes;
    }

    private Section runEstimate(Run run) {
        List<UnitOutcome> outcomes = new ArrayList<>();
        try (GdriveImportLockGuard.Scope ignored = lockGuard.bypass(new ImportContext(run.jobId(), run.projectId()))) {
            EstimateSectionWriter.Plan plan = estimateWriter.parse(run.ctx());
            int total = estimateWriter.total(plan);
            for (int i = 0; i < total; i++) {
                outcomes.add(estimateWriter.writeUnit(run.ctx(), plan, i));
            }
            return new Section(outcomes, estimateWriter.checkpoints(run.ctx(), plan), plan);
        }
    }

    private static SectionWriter.Checkpoint checkpoint(Section s, String code) {
        return s.checkpoints().stream().filter(c -> c.code().equals(code)).findFirst().orElseThrow();
    }

    private static BigDecimal bd(Object o) {
        return new BigDecimal(String.valueOf(o));
    }

    /** The effective labour total of the project's estimate. */
    private BigDecimal effectiveTotal(long projectId) {
        return tx().execute(s -> estimateDao.findByProjectId(projectId).orElseThrow().getLines().stream()
                .map(EstimateLineEntity::effectiveValueNet).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    private void fixtureEstimateEqualsParsedRowsMinusUnmatched(String fixture) {
        ParseCache cache = fixtureCache(fixture);
        OfertaData oferta = cache.get(ParseGroup.OFERTA).dataAs(OfertaData.class);
        Run run = start(cache);
        runRooms(run);
        Section section = runEstimate(run);

        List<OfertaLine> rows = oferta.lines().stream().filter(l -> l.qty() != null && l.qty().signum() > 0).toList();
        assertThat(rows).isNotEmpty();
        assertThat(section.outcomes()).hasSize(rows.size());

        BigDecimal parsedValue = rows.stream().map(l -> l.qty().multiply(l.price()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal unmatched = section.plan().unmatchedValue();
        BigDecimal estimateTotal = effectiveTotal(run.projectId());

        // Estimate total = parsed rows - unmatched value (per row rounding of a cent at most).
        BigDecimal tolerance = CENT.multiply(BigDecimal.valueOf(rows.size()));
        assertThat(estimateTotal.subtract(parsedValue.subtract(unmatched)).abs()).isLessThanOrEqualTo(tolerance);

        // The money checkpoint carries the compared figures and the unmatched value.
        SectionWriter.Checkpoint money = checkpoint(section, EstimateSectionWriter.CHECKPOINT_TOTAL);
        assertThat(bd(money.params().get("actual"))).isEqualByComparingTo(estimateTotal.setScale(2, RoundingMode.HALF_UP));
        assertThat(bd(money.params().get("expected"))).isEqualByComparingTo(oferta.contractTotal().setScale(2, RoundingMode.HALF_UP));
        assertThat(bd(money.params().get("unmatchedValue"))).isEqualByComparingTo(unmatched);

        // Every matched row became a line; unmatched rows are skipped and listed with their value.
        ImportReport report = run.report().build();
        long skipped = section.outcomes().stream().filter(o -> o == UnitOutcome.SKIPPED).count();
        assertThat(report.lists().getOrDefault(ReportCodes.UNMATCHED_WORKS, List.of())).hasSize((int) skipped);
        assertThat(section.plan().lines()).hasSize(rows.size());
        EstimateEntity estimate = tx().execute(s -> {
            EstimateEntity e = estimateDao.findByProjectId(run.projectId()).orElseThrow();
            e.getLines().forEach(l -> l.getRoomQtys().forEach(q -> q.getMaterials().size()));
            return e;
        });
        assertThat(estimate.getLines()).hasSize(rows.size() - (int) skipped);

        // Per-cell quantities come from the sheet and every cell carries the import marker with sheet and row.
        tx().executeWithoutResult(s -> {
            EstimateEntity e = estimateDao.findByProjectId(run.projectId()).orElseThrow();
            for (EstimateLineEntity line : e.getLines()) {
                OfertaLine row = rows.stream().filter(r -> line.getWorkItem().getCode().equals(r.lp())).findFirst()
                        .orElse(null);
                if (row == null) {
                    continue; // matched by name; the code is the catalog's
                }
                BigDecimal cellSum = BigDecimal.ZERO;
                for (EstimateLineRoomQtyEntity q : line.getRoomQtys()) {
                    cellSum = cellSum.add(q.getQuantity());
                    CellAiMeta meta = q.getAiMeta();
                    assertThat(meta).isNotNull();
                    assertThat(meta.rationale()).startsWith("import.sheetRow|sheet=Oferta|row=" + row.row() + "|matchBy=");
                    assertThat(meta.source().file()).isEqualTo("Oferta");
                    assertThat(meta.source().page()).isEqualTo(row.row());
                    assertThat(q.isVolumeOverridden()).isTrue();
                    String room = q.getRoom().getLabel();
                    if (!row.roomQty().isEmpty() && row.roomQty().containsKey(room)) {
                        assertThat(q.getQuantity()).isEqualByComparingTo(row.roomQty().get(room));
                    }
                }
                assertThat(cellSum).isEqualByComparingTo(row.qty());
            }
        });
        assertThat(checkpoint(section, EstimateSectionWriter.CHECKPOINT_AI_META).result()).isEqualTo("PASSED");
        assertThat(checkpoint(section, EstimateSectionWriter.CHECKPOINT_LINES_CREATED).passed())
                .isEqualTo(rows.size() - (int) skipped);
    }

    @Test
    void lok254EstimateTotalEqualsParsedRowsMinusUnmatched() {
        fixtureEstimateEqualsParsedRowsMinusUnmatched("lok254.xlsx");
    }

    @Test
    void noakowskiegoEstimateTotalEqualsParsedRowsMinusUnmatched() {
        fixtureEstimateEqualsParsedRowsMinusUnmatched("noakowskiego.xlsx");
    }

    @Test
    void unmatchedRowPriceDifferenceAndAreaSplitAreWrittenAndReported() {
        BigDecimal catalogPrice = jdbc.queryForObject("SELECT wp.net_price FROM work_prices wp JOIN work_items wi "
                + "ON wi.id = wp.work_item_id WHERE wi.code = '2.16'", BigDecimal.class);
        BigDecimal workbookPrice = catalogPrice.add(new BigDecimal("50.00"));
        BigDecimal catalog101 = jdbc.queryForObject("SELECT wp.net_price FROM work_prices wp JOIN work_items wi "
                + "ON wi.id = wp.work_item_id WHERE wi.code = '1.01'", BigDecimal.class);

        List<OfertaLine> lines = List.of(
                // 1.01: area unit, no room columns -> split by floor area 10:30 = 2.50 / 7.50, at the catalog price
                line("1.01", "Zabezpieczenie na czas prac okien, drzwi, drogi transportu", "m2", "10.00", catalog101,
                        Map.of(), 5),
                // not in the catalog: skipped, valued 100.00
                line("9.99", "Praca której nie ma", "kpl", "2", new BigDecimal("50.00"), Map.of(), 6),
                // 2.16: a price above the catalog, quantities for room b only
                line("2.16", "Obszycie stelażu WC płytą GK (do 120x100)", "kpl", "3", workbookPrice,
                        Map.of("b", new BigDecimal("3")), 7));
        BigDecimal contract = new BigDecimal("10.00").multiply(catalog101)
                .add(new BigDecimal("100.00")).add(new BigDecimal("3").multiply(workbookPrice));
        OfertaData data = new OfertaData(null, contract, null, null, null, List.of(), lines, List.of());
        ParseResult result = new ParseResult(ParseGroup.OFERTA, 1, true, data, List.of());
        Run run = start(new ParseCache(g -> result));
        long roomA = seedRoom(run.projectId(), "a", "10.00");
        long roomB = seedRoom(run.projectId(), "b", "30.00");

        Section section = runEstimate(run);

        assertThat(section.outcomes()).containsExactly(UnitOutcome.SUCCEEDED, UnitOutcome.SKIPPED,
                UnitOutcome.WARNED);
        ImportReport report = run.report().build();
        Map<String, Object> unmatched = report.lists().get(ReportCodes.UNMATCHED_WORKS).get(0);
        assertThat(unmatched.get("row")).isEqualTo(6);
        assertThat(bd(((Map<?, ?>) unmatched.get("params")).get("value"))).isEqualByComparingTo("100.00");
        Map<String, Object> priceDiff = report.lists().get(ReportCodes.PRICE_DIFFERENCE).get(0);
        assertThat(priceDiff.get("row")).isEqualTo(7);
        Map<?, ?> pp = (Map<?, ?>) priceDiff.get("params");
        assertThat(bd(pp.get("workbookPrice"))).isEqualByComparingTo(workbookPrice);
        assertThat(bd(pp.get("catalogPrice"))).isEqualByComparingTo(catalogPrice);
        assertThat(bd(pp.get("difference"))).isEqualByComparingTo("150.00");
        assertThat(report.lists().get(ReportCodes.PRICE_DIFFERENCE)).hasSize(1);

        tx().executeWithoutResult(s -> {
            EstimateEntity e = estimateDao.findByProjectId(run.projectId()).orElseThrow();
            assertThat(e.getLines()).hasSize(2);
            EstimateLineEntity area = e.getLines().stream().filter(l -> "1.01".equals(l.getWorkItem().getCode()))
                    .findFirst().orElseThrow();
            assertThat(area.getRoomQtys()).hasSize(2);
            for (EstimateLineRoomQtyEntity q : area.getRoomQtys()) {
                assertThat(q.getQuantity()).isEqualByComparingTo(q.getRoom().getId() == roomA ? "2.50" : "7.50");
                assertThat(q.getMaterials()).as("materials seeded from the norms").isNotNull();
            }
            assertThat(area.getUnitPriceOverride()).isEqualByComparingTo(area.getUnitPrice());

            EstimateLineEntity priced = e.getLines().stream().filter(l -> "2.16".equals(l.getWorkItem().getCode()))
                    .findFirst().orElseThrow();
            assertThat(priced.getRoomQtys()).hasSize(1);
            assertThat(priced.getRoomQtys().get(0).getRoom().getId()).isEqualTo(roomB);
            assertThat(priced.getUnitPrice()).isEqualByComparingTo(catalogPrice); // catalog price is not modified
            assertThat(priced.getUnitPriceOverride()).isEqualByComparingTo(workbookPrice);
            CellAiMeta meta = priced.getRoomQtys().get(0).getAiMeta();
            assertThat(meta.price()).isNotNull();
            assertThat(meta.price().basePrice()).isEqualByComparingTo(catalogPrice);
            assertThat(meta.price().effectivePrice()).isEqualByComparingTo(workbookPrice);
            assertThat(meta.price().reason()).isEqualTo(EstimateSectionWriter.PRICE_REASON_CODE);
            assertThat(meta.rationale()).isEqualTo("import.sheetRow|sheet=Oferta|row=7|matchBy=CODE");
        });
        assertThat(jdbc.queryForObject("SELECT wp.net_price FROM work_prices wp JOIN work_items wi ON wi.id = "
                + "wp.work_item_id WHERE wi.code = '2.16'", BigDecimal.class)).isEqualByComparingTo(catalogPrice);

        // 1.01 (10 m2 at catalog) + 2.16 (3 at the workbook price); the unmatched 100.00 is not in the estimate.
        BigDecimal expectedEstimate = new BigDecimal("10.00").multiply(catalog101)
                .add(new BigDecimal("3").multiply(workbookPrice)).setScale(2, RoundingMode.HALF_UP);
        assertThat(effectiveTotal(run.projectId())).isEqualByComparingTo(expectedEstimate);
        SectionWriter.Checkpoint money = checkpoint(section, EstimateSectionWriter.CHECKPOINT_TOTAL);
        assertThat(bd(money.params().get("actual"))).isEqualByComparingTo(expectedEstimate);
        assertThat(bd(money.params().get("expected"))).isEqualByComparingTo(contract.setScale(2, RoundingMode.HALF_UP));
        assertThat(bd(money.params().get("unmatchedValue"))).isEqualByComparingTo("100.00");
        // The only difference is the unmatched value, which the report shows as the reconciliation entry.
        assertThat(money.result()).isEqualTo("FAILED");
        Map<String, Object> mismatch = report.lists().get(ReportCodes.ESTIMATE_TOTAL_MISMATCH).get(0);
        assertThat(bd(((Map<?, ?>) mismatch.get("params")).get("difference"))).isEqualByComparingTo("-100.00");
        assertThat(checkpoint(section, EstimateSectionWriter.CHECKPOINT_LINES_CREATED).passed()).isEqualTo(2);
        assertThat(checkpoint(section, EstimateSectionWriter.CHECKPOINT_LINES_CREATED).total()).isEqualTo(3);
        assertThat(checkpoint(section, EstimateSectionWriter.CHECKPOINT_PRICES).passed()).isEqualTo(1);
    }

    private static OfertaLine line(String lp, String namePl, String unit, String qty, BigDecimal price,
                                   Map<String, BigDecimal> roomQty, int row) {
        BigDecimal q = new BigDecimal(qty);
        return new OfertaLine(lp, 1, namePl, null, unit, q, price, q.multiply(price), null, null, null, null, null,
                null, null, null, null, null, roomQty, row);
    }
}
