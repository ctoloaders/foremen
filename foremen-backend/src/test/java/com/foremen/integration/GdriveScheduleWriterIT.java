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
import java.util.function.Function;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.foremen.controller.model.schedule.BarEntry;
import com.foremen.controller.model.schedule.SaveBarsRequest;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.GdriveImportStatus;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.ProjectScheduleService;
import com.foremen.service.gdriveimport.GdriveImportLockGuard;
import com.foremen.service.gdriveimport.ImportContext;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel;
import com.foremen.service.gdriveimport.parse.ParseModel.GanttDay;
import com.foremen.service.gdriveimport.parse.ParseModel.HarmonogramPracData;
import com.foremen.service.gdriveimport.parse.ParseModel.ScheduleCategory;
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
import com.foremen.service.gdriveimport.writer.ScheduleSectionWriter;
import com.foremen.service.gdriveimport.writer.TeamSectionWriter;

/**
 * FOR-05-04b task 4.7 - the SCHEDULE section writer against the real schema and the seeded catalog: on the two
 * fixture workbooks (rooms, estimate and team written first by their writers) and on a synthetic schedule with an
 * empty category, a category without dates and a Gantt grid that disagrees with the dates. Also the import lock:
 * a manual bar save is refused while the job runs.
 *
 * <p>Repeatability: generator strategy - every test creates its own project and job under the per-instance run id.
 *
 * <p>Validates: Requirements 9.1, 9.2, 9.3, 9.4
 */
class GdriveScheduleWriterIT extends RoomsAutoimportItBase {

    private static final Path FIXTURES = Path.of("src/test/python/gdrive_import/fixtures");

    @Autowired private ScriptRunner scriptRunner;
    @Autowired private GdriveImportJobDao jobDao;
    @Autowired private GdriveImportLockGuard lockGuard;
    @Autowired private RoomsSectionWriter roomsWriter;
    @Autowired private EstimateSectionWriter estimateWriter;
    @Autowired private TeamSectionWriter teamWriter;
    @Autowired private ScheduleSectionWriter scheduleWriter;
    @Autowired private ProjectScheduleService scheduleService;

    private record Run(long projectId, long jobId, ImportReportBuilder report, SectionContext ctx) {
    }

    private record Section(List<UnitOutcome> outcomes, List<SectionWriter.Checkpoint> checkpoints,
                           ScheduleSectionWriter.Plan plan) {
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
        long projectId = createProject("gdrive-4.7");
        long jobId = tx().execute(s -> {
            GdriveImportJobEntity job = new GdriveImportJobEntity();
            job.setProjectId(projectId);
            job.setCreatedById(user("ADMIN").getId());
            job.setFileId("file-" + runId + "-" + projectId);
            job.setFileName("schedule-it.xlsx");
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

    private Section runSchedule(Run run) {
        List<UnitOutcome> outcomes = new ArrayList<>();
        try (GdriveImportLockGuard.Scope ignored = lockGuard.bypass(new ImportContext(run.jobId(), run.projectId()))) {
            ScheduleSectionWriter.Plan plan = scheduleWriter.parse(run.ctx());
            for (int i = 0; i < scheduleWriter.total(plan); i++) {
                outcomes.add(scheduleWriter.writeUnit(run.ctx(), plan, i));
            }
            return new Section(outcomes, scheduleWriter.checkpoints(run.ctx(), plan), plan);
        }
    }

    private static SectionWriter.Checkpoint checkpoint(Section s, String code) {
        return s.checkpoints().stream().filter(c -> c.code().equals(code)).findFirst().orElseThrow();
    }

    private List<Map<String, Object>> bars(long projectId) {
        return jdbc.queryForList("SELECT b.work_category_id, b.project_member_id, b.start_half_days, "
                + "b.duration_half_days, c.order_no FROM project_schedule_bars b "
                + "JOIN project_schedules s ON s.id = b.schedule_id "
                + "JOIN work_categories c ON c.id = b.work_category_id WHERE s.project_id = ? "
                + "ORDER BY c.order_no, b.project_member_id", projectId);
    }

    private void fixtureSchedule(String fixture) {
        ParseCache cache = fixtureCache(fixture);
        HarmonogramPracData harmonogram = cache.get(ParseGroup.HARMONOGRAM_PRAC).dataAs(HarmonogramPracData.class);
        Run run = start(cache);
        // The anchor of the half-day grid is the project start (set by the PROJECT section in a real job).
        tx().executeWithoutResult(s -> {
            var p = projectDao.findById(run.projectId()).orElseThrow();
            p.setStartDate(harmonogram.start());
            projectDao.save(p);
        });
        run(run, roomsWriter);
        run(run, estimateWriter);
        run(run, teamWriter);
        Section section = runSchedule(run);

        long withWork = harmonogram.categories().stream()
                .filter(c -> (c.days() != null && c.days().signum() != 0)
                        || (c.total() != null && c.total().signum() != 0)).count();
        assertThat(section.plan().bars()).hasSize((int) withWork);
        assertThat(section.outcomes()).hasSize(section.plan().bars().size() + section.plan().lines().size());

        // Bars: half-days follow Start/End from the project start; one bar row per covering member or one virtual bar.
        List<Map<String, Object>> stored = bars(run.projectId());
        assertThat(stored).isNotEmpty();
        long written = section.outcomes().subList(0, section.plan().bars().size()).stream()
                .filter(o -> o != UnitOutcome.SKIPPED).count();
        assertThat(written).isPositive();
        for (ScheduleSectionWriter.BarUnit unit : section.plan().bars()) {
            int[] expected = ScheduleSectionWriter.halfDays(harmonogram.start(), unit.category().start(),
                    unit.category().end());
            for (Map<String, Object> bar : stored) {
                if (((Number) bar.get("order_no")).intValue() == unit.category().no()) {
                    assertThat(((Number) bar.get("start_half_days")).intValue()).isEqualTo(expected[0]);
                    assertThat(((Number) bar.get("duration_half_days")).intValue()).isEqualTo(expected[1]);
                }
            }
        }
        // A category with zero days and zero value has no bar.
        harmonogram.categories().stream()
                .filter(c -> !ScheduleSectionWriterAccess.hasWork(c))
                .forEach(c -> assertThat(stored).noneMatch(b -> ((Number) b.get("order_no")).intValue() == c.no()));

        // Checkpoints: bars of the written categories, member bars as expected, no Gantt grid in the fixtures.
        assertThat(checkpoint(section, ScheduleSectionWriter.CHECKPOINT_BARS).passed())
                .isEqualTo(section.plan().bars().size() - (int) section.outcomes()
                        .subList(0, section.plan().bars().size()).stream()
                        .filter(o -> o == UnitOutcome.SKIPPED).count());
        SectionWriter.Checkpoint assignments = checkpoint(section, ScheduleSectionWriter.CHECKPOINT_ASSIGNMENTS);
        assertThat(assignments.passed()).isEqualTo(assignments.total());
        SectionWriter.Checkpoint gantt = checkpoint(section, ScheduleSectionWriter.CHECKPOINT_GANTT);
        assertThat(gantt.result()).isEqualTo("PASSED");
        assertThat(gantt.total()).isZero();

        // Distribution: every skipped worker line is in the report with worker, name and sum.
        ImportReport report = run.report().build();
        long skippedLines = section.outcomes().subList(section.plan().bars().size(), section.outcomes().size())
                .stream().filter(o -> o == UnitOutcome.SKIPPED).count();
        assertThat(report.lists().getOrDefault(ReportCodes.WORKER_LINE_UNMATCHED, List.of()))
                .hasSize((int) skippedLines);
        report.lists().getOrDefault(ReportCodes.WORKER_LINE_UNMATCHED, List.of()).forEach(e -> {
            @SuppressWarnings("unchecked")
            Map<String, Object> params = (Map<String, Object>) e.get("params");
            // "sum" is left out of the entry when the sheet line has no sum.
            assertThat(params).containsKeys("worker", "name", "reason");
        });
        // A line that was distributed gave its worker rooms of the estimated work.
        if (section.plan().lines().size() > skippedLines) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM project_schedule_assignments a "
                    + "JOIN project_schedules s ON s.id = a.schedule_id WHERE s.project_id = ?", Integer.class,
                    run.projectId())).isPositive();
        }
    }

    /** Package access to the pure rule without widening the writer's API. */
    private static final class ScheduleSectionWriterAccess {
        static boolean hasWork(ScheduleCategory c) {
            boolean days = c.days() != null && c.days().signum() != 0;
            BigDecimal value = c.total() != null ? c.total() : BigDecimal.ZERO;
            return days || value.signum() != 0;
        }
    }

    @Test
    void lok254FixtureWritesBarsMembersAndDistribution() {
        fixtureSchedule("lok254.xlsx");
    }

    @Test
    void noakowskiegoFixtureWritesBarsMembersAndDistribution() {
        fixtureSchedule("noakowskiego.xlsx");
    }

    @Test
    void syntheticScheduleSkipsEmptyAndDatelessCategoriesAndWarnsOnGanttMismatch() {
        LocalDate anchor = LocalDate.of(2025, 11, 6);
        ScheduleCategory empty = new ScheduleCategory(12, "DODATKI", BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, null, null, BigDecimal.ZERO, anchor, anchor, 22);
        ScheduleCategory dateless = new ScheduleCategory(3, "HYDRAULIKA STAN SUROWY", BigDecimal.TEN,
                BigDecimal.ZERO, BigDecimal.TEN, null, null, BigDecimal.ONE, null, null, 13);
        ScheduleCategory agree = new ScheduleCategory(1, "PRACE WSTĘPNE, DEMONTAŻE", BigDecimal.TEN,
                BigDecimal.ZERO, BigDecimal.TEN, null, null, BigDecimal.ONE, anchor, anchor.plusDays(1), 11);
        ScheduleCategory disagree = new ScheduleCategory(2, "KONSTRUKCJE I GK", BigDecimal.TEN, BigDecimal.ZERO,
                BigDecimal.TEN, null, null, BigDecimal.ONE, anchor.plusDays(1), anchor.plusDays(2), 12);
        var data = new HarmonogramPracData(null, anchor, anchor.plusDays(30), null,
                List.of(agree, disagree, dateless, empty),
                List.of(new GanttDay(1, anchor, anchor.plusDays(1)),
                        new GanttDay(2, anchor.plusDays(3), anchor.plusDays(5))));
        Function<ParseGroup, ParseResult> source = group -> group == ParseGroup.HARMONOGRAM_PRAC
                ? new ParseResult(group, 1, true, data, List.of())
                : new ParseResult(group, 1, true, new ParseModel.WorkersData(List.of(), List.of()), List.of());
        Run run = start(new ParseCache(source));

        Section section = runSchedule(run);

        // The empty category has no unit; the others are bar units (no estimate here, so nothing is written).
        assertThat(section.plan().bars()).extracting(b -> b.category().no()).containsExactly(1, 2, 3);
        assertThat(section.plan().bars().get(2).startHalfDays()).isNull();
        ImportReport report = run.report().build();
        assertThat(report.lists().get(ReportCodes.SCHEDULE_WITHOUT_DATES)).hasSize(1);
        assertThat(report.lists().get(ReportCodes.GANTT_DATE_MISMATCH)).hasSize(1);
        SectionWriter.Checkpoint gantt = checkpoint(section, ScheduleSectionWriter.CHECKPOINT_GANTT);
        assertThat(gantt.total()).isEqualTo(2);
        assertThat(gantt.passed()).isEqualTo(1);
        assertThat(gantt.result()).isEqualTo("WARNED");
        assertThat(bars(run.projectId())).isEmpty();
    }

    @Test
    void manualBarSaveIsRefusedWhileTheImportRuns() {
        Run run = start(new ParseCache(g -> new ParseResult(g, 1, true,
                new ParseModel.WorkersData(List.of(), List.of()), List.of())));
        assertThatThrownBy(() -> scheduleService.saveBars(run.projectId(),
                new SaveBarsRequest(0L, List.of(new BarEntry(null, 1L, 1.0, 1.0)))))
                .isInstanceOfSatisfying(ForemenApiException.class,
                        e -> assertThat(e.getMessageCode()).isEqualTo("error.gdriveImport.locked"));
    }
}
