package com.foremen.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.GdriveImportStatus;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.WorkReportService;
import com.foremen.service.gdriveimport.GdriveImportLockGuard;
import com.foremen.service.gdriveimport.ImportContext;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel.WorkersData;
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
import com.foremen.service.gdriveimport.writer.ScheduleSectionWriter;
import com.foremen.service.gdriveimport.writer.TeamSectionWriter;
import com.foremen.service.gdriveimport.writer.WorkReportsSectionWriter;
import com.foremen.service.model.WorkReportServiceExtendedModel;

/**
 * FOR-05-04b task 4.8 - the WORK_REPORTS section writer against the real schema and the seeded catalog, on the two
 * fixture workbooks (rooms, estimate, team and schedule written first by their writers). Checks that every report
 * is {@code SUBMITTED}, that none is {@code APPROVED}, that no payroll line exists, that the room rows add up to
 * the worker line, the price fields and the period, and that a manual report write is refused while the job runs.
 *
 * <p>Repeatability: generator strategy - every test creates its own project and job under the per-instance run id.
 *
 * <p>Validates: Requirements 10.1, 10.2, 10.3, 10.4, 10.5, 10.6
 */
class GdriveWorkReportsWriterIT extends RoomsAutoimportItBase {

    private static final Path FIXTURES = Path.of("src/test/python/gdrive_import/fixtures");

    @Autowired private ScriptRunner scriptRunner;
    @Autowired private GdriveImportJobDao jobDao;
    @Autowired private GdriveImportLockGuard lockGuard;
    @Autowired private RoomsSectionWriter roomsWriter;
    @Autowired private EstimateSectionWriter estimateWriter;
    @Autowired private TeamSectionWriter teamWriter;
    @Autowired private ScheduleSectionWriter scheduleWriter;
    @Autowired private WorkReportsSectionWriter reportsWriter;
    @Autowired private WorkReportService reportService;

    private record Run(long projectId, long jobId, ImportReportBuilder report, SectionContext ctx) {
    }

    @BeforeEach
    void admin() {
        var auth = new UsernamePasswordAuthenticationToken(String.valueOf(user("ADMIN").getId()), null,
                List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private Run start(ParseCache cache) {
        long projectId = createProject("gdrive-4.8");
        long jobId = tx().execute(s -> {
            GdriveImportJobEntity job = new GdriveImportJobEntity();
            job.setProjectId(projectId);
            job.setCreatedById(user("ADMIN").getId());
            job.setFileId("file-" + runId + "-" + projectId);
            job.setFileName("reports-it.xlsx");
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

    private <P> List<UnitOutcome> run(Run run, SectionWriter<P> writer) {
        List<UnitOutcome> outcomes = new ArrayList<>();
        try (GdriveImportLockGuard.Scope ignored = lockGuard.bypass(new ImportContext(run.jobId(), run.projectId()))) {
            P plan = writer.parse(run.ctx());
            for (int i = 0; i < writer.total(plan); i++) {
                outcomes.add(writer.writeUnit(run.ctx(), plan, i));
            }
        }
        return outcomes;
    }

    private void fixtureReports(String fixture) {
        ParseCache cache = fixtureCache(fixture);
        Run run = start(cache);
        run(run, roomsWriter);
        run(run, estimateWriter);
        run(run, teamWriter);
        run(run, scheduleWriter);

        List<UnitOutcome> outcomes = new ArrayList<>();
        List<SectionWriter.Checkpoint> checkpoints;
        WorkReportsSectionWriter.Plan plan;
        try (GdriveImportLockGuard.Scope ignored = lockGuard.bypass(new ImportContext(run.jobId(), run.projectId()))) {
            plan = reportsWriter.parse(run.ctx());
            for (int i = 0; i < reportsWriter.total(plan); i++) {
                outcomes.add(reportsWriter.writeUnit(run.ctx(), plan, i));
            }
            checkpoints = reportsWriter.checkpoints(run.ctx(), plan);
        }
        assertThat(outcomes).hasSize(plan.lines().size());
        long written = outcomes.stream().filter(o -> o != UnitOutcome.SKIPPED).count();

        List<Map<String, Object>> reports = jdbc.queryForList("SELECT id, status, worker_id, total_quantity, "
                + "payroll_base_price, client_unit_price, performed_from, performed_to, author_id, approved_by_id "
                + "FROM work_reports WHERE project_id = ?", run.projectId());
        assertThat(reports).hasSize((int) written);
        assertThat(reports).allSatisfy(r -> {
            assertThat(r.get("status")).isEqualTo("SUBMITTED");
            assertThat(r.get("approved_by_id")).isNull();
            assertThat(((Number) r.get("author_id")).longValue()).isEqualTo(user("ADMIN").getId());
            LocalDate from = ((java.sql.Date) r.get("performed_from")).toLocalDate();
            LocalDate to = ((java.sql.Date) r.get("performed_to")).toLocalDate();
            assertThat(to).isBeforeOrEqualTo(LocalDate.now());
            assertThat(from).isBeforeOrEqualTo(to);
            // The room rows add up to the report quantity.
            BigDecimal rooms = jdbc.queryForObject("SELECT COALESCE(SUM(quantity), 0) FROM work_report_rooms "
                    + "WHERE report_id = ?", BigDecimal.class, r.get("id"));
            assertThat(rooms).isEqualByComparingTo((BigDecimal) r.get("total_quantity"));
        });
        assertThat(written).as("reports of the fixture").isPositive();

        // Requirement 10.2: nothing approved, so no payroll line either.
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_reports WHERE project_id = ? AND status = 'APPROVED'",
                Integer.class, run.projectId())).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM worker_payroll_lines WHERE worker_id IN "
                + "(SELECT DISTINCT worker_id FROM work_reports WHERE project_id = ?)", Integer.class,
                run.projectId())).isZero();

        // The sum of the reported quantities of a work does not exceed the worker lines of the sheet.
        WorkersData workers = cache.get(ParseGroup.WORKERS).dataAs(WorkersData.class);
        BigDecimal sheetQty = workers.workers().stream().flatMap(w -> w.lines().stream())
                .map(l -> l.qty() == null ? BigDecimal.ZERO : l.qty()).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal reported = reports.stream().map(r -> (BigDecimal) r.get("total_quantity"))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(reported.compareTo(sheetQty)).isLessThanOrEqualTo(0);

        SectionWriter.Checkpoint created = checkpoints.stream()
                .filter(c -> c.code().equals(WorkReportsSectionWriter.CHECKPOINT_REPORTS)).findFirst().orElseThrow();
        assertThat(created.passed()).isEqualTo((int) written);
        SectionWriter.Checkpoint noApproved = checkpoints.stream()
                .filter(c -> c.code().equals(WorkReportsSectionWriter.CHECKPOINT_NO_APPROVED)).findFirst()
                .orElseThrow();
        assertThat(noApproved.result()).isEqualTo("PASSED");
        assertThat(noApproved.passed()).isZero();

        ImportReport report = run.report().build();
        report.lists().getOrDefault(ReportCodes.PROGRESS_WITHOUT_WORKER, List.of()).forEach(e -> {
            @SuppressWarnings("unchecked")
            Map<String, Object> params = (Map<String, Object>) e.get("params");
            assertThat(params).containsKeys("name", "progress", "reported", "difference");
        });
    }

    @Test
    void lok254FixtureWritesSubmittedReportsOnly() {
        fixtureReports("lok254.xlsx");
    }

    @Test
    void noakowskiegoFixtureWritesSubmittedReportsOnly() {
        fixtureReports("noakowskiego.xlsx");
    }

    @Test
    void manualReportWriteIsRefusedWhileTheImportRuns() {
        Run run = start(new ParseCache(g -> new com.foremen.service.gdriveimport.parse.ParseResult(g, 1, true,
                new WorkersData(List.of(), List.of()), List.of())));
        WorkReportServiceExtendedModel model = new WorkReportServiceExtendedModel();
        model.setProjectId(run.projectId());

        assertThatThrownBy(() -> reportService.create(model)).isInstanceOfSatisfying(ForemenApiException.class,
                e -> assertThat(e.getMessageCode()).isEqualTo("error.gdriveImport.locked"));
    }

    @Test
    void importedCreateIsRefusedOutsideTheImportScope() {
        Run run = start(new ParseCache(g -> new com.foremen.service.gdriveimport.parse.ParseResult(g, 1, true,
                new WorkersData(List.of(), List.of()), List.of())));

        assertThatThrownBy(() -> reportService.createImported(run.projectId(), 1L, 1L, LocalDate.now(),
                LocalDate.now(), null, null, List.of())).isInstanceOf(ForemenApiException.class);
    }
}
