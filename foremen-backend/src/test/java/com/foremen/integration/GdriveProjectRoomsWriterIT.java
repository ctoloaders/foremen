package com.foremen.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.GdriveImportStatus;
import com.foremen.dao.model.MeasureSource;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.RoomEntity;
import com.foremen.service.gdriveimport.GdriveImportLockGuard;
import com.foremen.service.gdriveimport.ImportContext;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel;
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
import com.foremen.service.gdriveimport.writer.ProjectSectionWriter;
import com.foremen.service.gdriveimport.writer.RoomsSectionWriter;

/**
 * FOR-05-04b task 4.2 - the PROJECT and ROOMS section writers against the real schema, on the fixture
 * workbooks (real parser scripts) and on a synthetic parse result that holds the duplicate {@code salon}
 * and a numeric header with data.
 *
 * <p>Repeatability: generator strategy - every test creates its own project and job under the per-instance
 * run id; nothing is shared between tests.
 *
 * <p>Validates: Requirements 5.1, 5.2, 5.3, 5.4, 5.5, 5.6, 21.1
 */
class GdriveProjectRoomsWriterIT extends RoomsAutoimportItBase {

    private static final Path FIXTURES = Path.of("src/test/python/gdrive_import/fixtures");

    @Autowired private ScriptRunner scriptRunner;
    @Autowired private GdriveImportJobDao jobDao;
    @Autowired private GdriveImportLockGuard lockGuard;
    @Autowired private ProjectSectionWriter projectWriter;
    @Autowired private RoomsSectionWriter roomsWriter;

    private record Run(long projectId, long jobId, ImportReportBuilder report, SectionContext ctx) {
    }

    private Run start(String fileName, ParseCache cache) {
        long projectId = createProject("gdrive-4.2");
        String stem = fileName.substring(0, fileName.lastIndexOf('.'));
        tx().executeWithoutResult(s -> {
            ProjectEntity p = projectDao.findById(projectId).orElseThrow();
            p.setName(stem); // what GdriveImportService.start stores when the user typed no name
            projectDao.save(p);
        });
        long jobId = tx().execute(s -> {
            GdriveImportJobEntity job = new GdriveImportJobEntity();
            job.setProjectId(projectId);
            job.setCreatedById(user("ADMIN").getId());
            job.setFileId("file-" + runId + "-" + projectId);
            job.setFileName(fileName);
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

    /** Runs parse, total, every unit and the checkpoints of a writer inside the import's bypass scope. */
    private <P> List<UnitOutcome> runSection(SectionWriter<P> writer, Run run, List<SectionWriter.Checkpoint> cps) {
        List<UnitOutcome> outcomes = new ArrayList<>();
        try (GdriveImportLockGuard.Scope ignored = lockGuard.bypass(new ImportContext(run.jobId(), run.projectId()))) {
            P plan = writer.parse(run.ctx());
            int total = writer.total(plan);
            for (int i = 0; i < total; i++) {
                outcomes.add(writer.writeUnit(run.ctx(), plan, i));
            }
            cps.addAll(writer.checkpoints(run.ctx(), plan));
        }
        return outcomes;
    }

    private List<RoomEntity> rooms(long projectId) {
        return tx().execute(s -> roomDao.findByProjectId(projectId));
    }

    private List<String> typeCodes(long projectId) {
        return tx().execute(s -> roomDao.findByProjectId(projectId).stream()
                .map(r -> r.getRoomType().getCode()).toList());
    }

    private static List<String> codes(List<SectionWriter.Checkpoint> cps) {
        return cps.stream().map(SectionWriter.Checkpoint::code).toList();
    }

    @Test
    void lok254CreatesRoomsWithDataOnlyAndFillsTheCard() {
        Run run = start("lok254.xlsx", fixtureCache("lok254.xlsx"));
        List<SectionWriter.Checkpoint> projectCps = new ArrayList<>();
        List<UnitOutcome> projectOutcomes = runSection(projectWriter, run, projectCps);
        List<SectionWriter.Checkpoint> roomCps = new ArrayList<>();
        List<UnitOutcome> roomOutcomes = runSection(roomsWriter, run, roomCps);

        ProjectEntity project = tx().execute(s -> projectDao.findById(run.projectId()).orElseThrow());
        assertThat(projectOutcomes).hasSize(1);
        assertThat(project.getName()).isEqualTo("lok254"); // Inwestycja is empty in this workbook
        assertThat(project.getStartDate()).isEqualTo(LocalDate.of(2025, 11, 6));
        assertThat(project.getEndDate()).isEqualTo(LocalDate.of(2025, 11, 30));
        assertThat(projectCps).extracting(SectionWriter.Checkpoint::code).containsExactly("projectCardFilled", "projectStatusDetected");

        // Only the three columns with data; the empty salon 2 duplicate column makes no room.
        List<RoomEntity> rooms = rooms(run.projectId());
        assertThat(rooms).extracting(RoomEntity::getLabel).containsExactly("salon", "sypialnia", "laz1");
        assertThat(rooms).allSatisfy(r -> {
            assertThat(r.isAiImported()).isTrue();
            assertThat(r.getGeometry()).isNull();
            assertThat(r.getFloorAreaSource()).isEqualTo(MeasureSource.MANUAL);
            assertThat(r.getFloorArea()).isNotNull();
        });
        assertThat(roomOutcomes).hasSize(3);
        assertThat(codes(roomCps)).containsExactly("roomsCreated", "floorAreaMatches", "roomTypesResolved", "unmappedMetrics");
        assertThat(roomCps.get(0).result()).isEqualTo("PASSED");
        assertThat(roomCps.get(1).result()).isEqualTo("PASSED");
    }

    @Test
    void noakowskiegoTakesTheNameFromInwestycjaAndSkipsEmptyColumns() {
        Run run = start("noakowskiego.xlsx", fixtureCache("noakowskiego.xlsx"));
        runSection(projectWriter, run, new ArrayList<>());
        List<SectionWriter.Checkpoint> roomCps = new ArrayList<>();
        runSection(roomsWriter, run, roomCps);

        ProjectEntity project = tx().execute(s -> projectDao.findById(run.projectId()).orElseThrow());
        assertThat(project.getName()).isEqualTo("Noakowskiego");
        List<RoomEntity> rooms = rooms(run.projectId());
        assertThat(rooms).extracting(RoomEntity::getLabel).containsExactly("Sala1", "Sala2", "Wc/M", "Wc/k");
        assertThat(typeCodes(run.projectId())).doesNotContainNull().hasSize(4);
        assertThat(roomCps.get(1).result()).isEqualTo("PASSED");
    }

    @Test
    void duplicateSalonNumericHeaderAndUnmappedMetricAreWrittenAndReported() {
        ParseModel.RoomMetrics m = new ParseModel.RoomMetrics(new BigDecimal("12.50"), new BigDecimal("30.00"),
                new BigDecimal("14.00"), new BigDecimal("2"), new BigDecimal("2.05"), new BigDecimal("0.90"),
                new BigDecimal("3.69"), new BigDecimal("1.5"), new BigDecimal("0.5"), null, null, null,
                new BigDecimal("4"), new BigDecimal("2.60"));
        ParseModel.WymiaryData data = new ParseModel.WymiaryData(List.of(
                new ParseModel.Room("salon", "salon", "C", 2, m),
                new ParseModel.Room("salon 2", "salon", "F", 2, m),
                new ParseModel.Room("Room 3", null, "G", 2, m),
                new ParseModel.Room("Xyzzy", "Xyzzy", "H", 2, m)),
                new ParseModel.RoomMetrics(new BigDecimal("50.00"), null, null, null, null, null, null, null, null,
                        null, null, null, null, null),
                List.of(), List.of("Pow sufit"));
        ParseResult result = new ParseResult(ParseGroup.WYMIARY, 1, true, data,
                List.of(new ParseModel.Diagnostic("unmappedMetric", "Wymiary", "A17", "Pow sufit")));
        Run run = start("synthetic.xlsx", new ParseCache(g -> result));

        List<SectionWriter.Checkpoint> cps = new ArrayList<>();
        List<UnitOutcome> outcomes = runSection(roomsWriter, run, cps);

        List<RoomEntity> rooms = rooms(run.projectId());
        assertThat(rooms).extracting(RoomEntity::getLabel).containsExactly("salon", "salon 2", "Room 3", "Xyzzy");
        // salon and "salon 2" both resolve to the salon type; "Room 3" and "Xyzzy" get the neutral type.
        assertThat(typeCodes(run.projectId())).containsExactly("salon", "salon",
                RoomsSectionWriter.NEUTRAL_TYPE_CODE, RoomsSectionWriter.NEUTRAL_TYPE_CODE);
        assertThat(rooms.get(0).getDoorCount()).isEqualTo(2);
        assertThat(rooms.get(0).getInternalCorners()).isEqualTo(4);
        assertThat(rooms.get(0).getCeilingHeight()).isEqualByComparingTo("2.60");
        assertThat(rooms.get(0).getWallGap()).isEqualByComparingTo("1.5");
        assertThat(rooms.get(0).getFinishGap()).isEqualByComparingTo("0.5");
        assertThat(rooms.get(0).getWallArea()).isEqualByComparingTo("30.00"); // kept as given, not recalculated

        assertThat(outcomes).containsExactly(UnitOutcome.SUCCEEDED, UnitOutcome.WARNED, UnitOutcome.WARNED,
                UnitOutcome.WARNED);
        ImportReport report = run.report().build();
        assertThat(report.lists().get(ReportCodes.ROOM_NAME_DUPLICATE)).hasSize(1);
        assertThat(report.lists().get(ReportCodes.ROOM_NAME_GENERATED)).hasSize(1);
        assertThat(report.lists().get(ReportCodes.ROOM_TYPE_UNRESOLVED)).hasSize(2);
        assertThat(report.lists().get(ReportCodes.UNMAPPED_METRIC)).hasSize(1);
        assertThat(report.lists().get(ReportCodes.UNMAPPED_METRIC).get(0).get("row")).isEqualTo(17);

        // floor area 4 x 12.50 = 50.00 matches the sum column; one unmapped metric warns.
        Map<String, SectionWriter.Checkpoint> byCode = new java.util.HashMap<>();
        cps.forEach(c -> byCode.put(c.code(), c));
        assertThat(byCode.get("floorAreaMatches").result()).isEqualTo("PASSED");
        assertThat(byCode.get("unmappedMetrics").result()).isEqualTo("WARNED");
        assertThat(byCode.get("roomsCreated").passed()).isEqualTo(4);
    }
}
