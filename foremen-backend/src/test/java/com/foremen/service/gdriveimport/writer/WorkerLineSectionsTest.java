package com.foremen.service.gdriveimport.writer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import com.foremen.controller.model.schedule.AssignRoomsRequest;
import com.foremen.dao.EstimateLineDao;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.GdriveImportSectionDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.ProjectScheduleAssignmentDao;
import com.foremen.dao.ProjectScheduleBarDao;
import com.foremen.dao.ProjectScheduleDao;
import com.foremen.dao.WorkCategoryDao;
import com.foremen.dao.WorkItemDao;
import com.foremen.dao.model.WorkCategoryEntity;
import com.foremen.dao.model.WorkItemEntity;
import com.foremen.service.ProjectScheduleService;
import com.foremen.service.gdriveimport.parse.ParseModel.OfertaLine;
import com.foremen.service.gdriveimport.parse.ParseModel.ScheduleCategory;
import com.foremen.service.gdriveimport.parse.ParseModel.Worker;
import com.foremen.service.gdriveimport.parse.ParseModel.WorkerLine;
import com.foremen.service.gdriveimport.report.ImportReport;
import com.foremen.service.gdriveimport.report.ImportReportBuilder;
import com.foremen.service.gdriveimport.report.ReportCodes;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionProgress;
import com.foremen.service.gdriveimport.section.UnitOutcome;
import com.foremen.service.gdriveimport.writer.WorkerLineStageResolver.Confidence;
import com.foremen.service.gdriveimport.writer.WorkerLineStageResolver.Context;
import com.foremen.service.gdriveimport.writer.WorkerLineStageResolver.Placement;
import com.foremen.service.schedule.ScheduleAssignmentService;

/**
 * FOR-05-04c task 23.4 - the three sections ({@code TEAM}, {@code SCHEDULE}, {@code WORK_REPORTS}) read one
 * {@link Context} built by {@link WorkerLineStages}. These tests cover the shared outcome of a line whose Oferta
 * and catalogue categories differ, a fuzzy match, an ambiguous name, a stage without dates, and the member
 * category agreeing between {@code TEAM} and {@code SCHEDULE}.
 *
 * <p>Validates: Requirements 29.2, 29.3, 29.4, 29.5, 29.7
 */
class WorkerLineSectionsTest {

    private static final LocalDate D1 = LocalDate.of(2026, 3, 1);
    private static final LocalDate D2 = LocalDate.of(2026, 3, 10);
    private static final String SHEET = "Jan Kowalski";

    private final WorkerLineStageResolver resolver = new WorkerLineStageResolver();

    // ------------------------------------------------------------------ fixtures

    private static WorkCategoryEntity category(long id, int orderNo, String namePl) {
        WorkCategoryEntity c = new WorkCategoryEntity();
        c.setId(id);
        c.setOrderNo(orderNo);
        c.setNamePL(namePl);
        c.setNameRU(namePl);
        return c;
    }

    private static WorkItemEntity work(long id, String code, String namePl, String nameRu, WorkCategoryEntity c) {
        WorkItemEntity w = new WorkItemEntity();
        w.setId(id);
        w.setCode(code);
        w.setNamePL(namePl);
        w.setNameRU(nameRu);
        w.setWorkCategory(c);
        w.setActive(true);
        return w;
    }

    private static final WorkCategoryEntity WALLS = category(10L, 1, "Sciany");
    private static final WorkCategoryEntity FLOORS = category(20L, 2, "Podlogi");
    private static final WorkItemEntity PLASTER = work(1L, "1.1", "Tynkowanie scian", "Штукатурка стен", WALLS);
    private static final WorkItemEntity PAINT = work(2L, "2.1", "Malowanie podlog", "Покраска полов", FLOORS);

    private static OfertaLine oferta(String lp, Integer category, String pl, String ru) {
        return new OfertaLine(lp, category, pl, ru, "m2", null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, 1);
    }

    private static ScheduleCategory stage(int no, String name, LocalDate from, LocalDate to) {
        return new ScheduleCategory(no, name, null, null, null, null, null, null, from, to);
    }

    private static WorkerLine line(String ru, int row) {
        return new WorkerLine(ru, "m2", BigDecimal.TEN, BigDecimal.ONE, BigDecimal.TEN, row);
    }

    private static Worker worker(WorkerLine... lines) {
        return new Worker(SHEET, SHEET, null, List.of(lines));
    }

    private static Context context(List<WorkItemEntity> works, List<OfertaLine> oferta, List<ScheduleCategory> stages) {
        return WorkerLineStages.build(works, oferta, stages);
    }

    // ------------------------------------------------------------------ SCHEDULE harness

    private final ScheduleAssignmentService assignmentService = mock(ScheduleAssignmentService.class);
    private final PlatformTransactionManager txm = mock(PlatformTransactionManager.class);
    private final ImportReportBuilder reportBuilder = new ImportReportBuilder();
    private final SectionContext ctx = new SectionContext(7L, 1L, 2L, null, null,
            new SectionProgress(s -> { }, 20), reportBuilder, () -> false);
    private final ScheduleSectionWriter schedule;

    WorkerLineSectionsTest() {
        when(txm.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        schedule = new ScheduleSectionWriter(mock(ProjectScheduleService.class), assignmentService,
                mock(ProjectScheduleDao.class), mock(ProjectScheduleBarDao.class), mock(EstimateLineDao.class),
                mock(ProjectDao.class), mock(WorkCategoryDao.class), mock(WorkItemDao.class),
                mock(ProjectScheduleAssignmentDao.class), mock(GdriveImportJobDao.class),
                mock(GdriveImportSectionDao.class), mock(EntityManager.class), txm);
    }

    private UnitOutcome writeLine(Context stages, Worker worker) {
        var plan = new ScheduleSectionWriter.Plan(List.of(),
                List.of(new ScheduleSectionWriter.LineUnit(worker, worker.lines().get(0))), stages);
        return schedule.writeUnit(ctx, plan, 0);
    }

    private List<Map<String, Object>> entries(String code) {
        ImportReport report = reportBuilder.build();
        return report.lists().getOrDefault(code, List.of());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> params(Map<String, Object> entry) {
        return (Map<String, Object>) entry.get("params");
    }

    // ------------------------------------------------------------------ tests

    @Test
    void oferta_and_catalogue_categories_differ_the_oferta_stage_wins_and_schedule_reports_conflict() {
        // The Oferta row sits in category 2 (floors) while the catalogue puts the work in walls (stage 1).
        Context stages = context(List.of(PLASTER, PAINT),
                List.of(oferta("1.1", 2, "Tynkowanie scian", "Штукатурка стен")),
                List.of(stage(1, "Sciany", D1, D2), stage(2, "Podlogi", D1, D2)));
        Worker w = worker(line("Штукатурка стен", 5));

        Placement p = resolver.place(w.lines().get(0), stages);
        assertThat(p.placed()).isTrue();
        assertThat(p.stageNo()).isEqualTo(2);
        assertThat(p.stageConflict()).isTrue();
        assertThat(p.confidence()).isEqualTo(Confidence.MEDIUM);

        writeLine(stages, w);

        var conflicts = entries(ReportCodes.WORKER_LINE_STAGE_CONFLICT);
        assertThat(conflicts).hasSize(1);
        assertThat(params(conflicts.get(0))).containsEntry("stage", 2).containsEntry("worker", SHEET);
        assertThat(entries(ReportCodes.WORKER_LINE_FUZZY_MATCHED)).isEmpty();
    }

    @Test
    void a_fuzzy_match_is_placed_with_medium_confidence_and_reported_as_fuzzy() {
        Context stages = context(List.of(PLASTER, PAINT), List.of(),
                List.of(stage(1, "Sciany", D1, D2), stage(2, "Podlogi", D1, D2)));
        WorkerLine typo = line("Покраска полоф", 9);

        Placement p = resolver.place(typo, stages);
        assertThat(p.placed()).isTrue();
        assertThat(p.fuzzy()).isTrue();
        assertThat(p.workItemId()).isEqualTo(2L);
        assertThat(p.confidence()).isEqualTo(Confidence.MEDIUM);

        writeLine(stages, worker(typo));

        var fuzzy = entries(ReportCodes.WORKER_LINE_FUZZY_MATCHED);
        assertThat(fuzzy).hasSize(1);
        assertThat(params(fuzzy.get(0))).containsEntry("name", "Покраска полоф")
                .containsEntry("matchedName", "Покраска полов");
        assertThat((Double) params(fuzzy.get(0)).get("similarity")).isGreaterThanOrEqualTo(0.85);
    }

    @Test
    void an_ambiguous_name_is_unmatched_and_creates_no_assignment() {
        WorkItemEntity white = work(3L, "3.1", "Malowanie biale", "Покраска стен белая", WALLS);
        WorkItemEntity whiter = work(4L, "3.2", "Malowanie biale 2", "Покраска стен белой", WALLS);
        Context stages = context(List.of(white, whiter), List.of(), List.of(stage(1, "Sciany", D1, D2)));
        Worker w = worker(line("Покраска стен белаяя", 4));

        Placement p = resolver.place(w.lines().get(0), stages);
        assertThat(p.placed()).isFalse();
        assertThat(p.unmatchedReason()).isEqualTo(WorkerLineStageResolver.REASON_AMBIGUOUS_WORK);

        assertThat(writeLine(stages, w)).isEqualTo(UnitOutcome.SKIPPED);

        var unmatched = entries(ReportCodes.WORKER_LINE_UNMATCHED);
        assertThat(unmatched).hasSize(1);
        assertThat(params(unmatched.get(0))).containsEntry("reason", "ambiguousWork");
        assertThat(entries(ReportCodes.WORKER_LINE_FUZZY_MATCHED)).isEmpty();
        verify(assignmentService, never()).assign(any(AssignRoomsRequest.class));
    }

    @Test
    void a_stage_without_dates_leaves_the_line_unmatched_and_creates_no_assignment() {
        Context stages = context(List.of(PLASTER, PAINT),
                List.of(oferta("1.1", 1, "Tynkowanie scian", "Штукатурка стен")),
                List.of(stage(1, "Sciany", D1, null), stage(2, "Podlogi", D1, D2)));
        Worker w = worker(line("Штукатурка стен", 6));

        assertThat(resolver.place(w.lines().get(0), stages).unmatchedReason()).isEqualTo("noStageDates");

        assertThat(writeLine(stages, w)).isEqualTo(UnitOutcome.SKIPPED);

        var unmatched = entries(ReportCodes.WORKER_LINE_UNMATCHED);
        assertThat(unmatched).hasSize(1);
        assertThat(params(unmatched.get(0))).containsEntry("reason", "noStageDates").containsEntry("name",
                "Штукатурка стен");
        verify(assignmentService, never()).assign(any(AssignRoomsRequest.class));
    }

    @Test
    void team_member_categories_equal_the_catalogue_category_of_every_line_the_schedule_places() {
        // One conflicting line, one line on a stage without dates, one fuzzy line: TEAM still derives the
        // catalogue category of the work for each, the same one the schedule uses for the assignment.
        Context stages = context(List.of(PLASTER, PAINT),
                List.of(oferta("1.1", 2, "Tynkowanie scian", "Штукатурка стен")),
                List.of(stage(1, "Sciany", D1, D2), stage(2, "Podlogi", D1, null)));
        Worker w = worker(line("Штукатурка стен", 5), line("Покраска полоф", 6));

        List<Long> team = TeamSectionWriter.categoriesOf(w, resolver, stages);

        assertThat(team).containsExactly(10L, 20L);
        for (WorkerLine l : w.lines()) {
            Placement p = resolver.place(l, stages);
            assertThat(p.workItemId()).isNotNull();
            assertThat(team).contains(stages.catalogueCategoryByWork().get(p.workItemId()));
        }
        // the line on the dateless stage is unmatched for SCHEDULE, but its category is still covered in TEAM
        assertThat(resolver.place(w.lines().get(0), stages).unmatchedReason()).isEqualTo("noStageDates");
    }

    @Test
    void a_line_not_in_the_estimate_gives_the_member_no_category() {
        Context stages = context(List.of(PLASTER, PAINT), List.of(), List.of(stage(1, "Sciany", D1, D2)));
        Worker w = worker(line("Совсем другая работа", 3));

        assertThat(TeamSectionWriter.categoriesOf(w, resolver, stages)).isEmpty();
        assertThat(resolver.place(w.lines().get(0), stages).unmatchedReason()).isEqualTo("notInEstimate");
    }
}
