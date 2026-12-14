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

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.foremen.controller.model.AddLineRequest;
import com.foremen.dao.EstimateAmendmentDao;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.model.AmendmentStatus;
import com.foremen.dao.model.ChangeType;
import com.foremen.dao.model.EstimateAmendmentEntity;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.GdriveImportStatus;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.execution.amendment.AmendmentService;
import com.foremen.service.execution.amendment.AmendmentSigningService;
import com.foremen.service.gdriveimport.GdriveImportLockGuard;
import com.foremen.service.gdriveimport.ImportContext;
import com.foremen.service.gdriveimport.ImportLifecycleService;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel.Annex;
import com.foremen.service.gdriveimport.parse.ParseModel.DodatkoweData;
import com.foremen.service.gdriveimport.report.ImportReport;
import com.foremen.service.gdriveimport.report.ImportReportBuilder;
import com.foremen.service.gdriveimport.report.ReportCodes;
import com.foremen.service.gdriveimport.script.ScriptRunner;
import com.foremen.service.gdriveimport.section.ParseCache;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionProgress;
import com.foremen.service.gdriveimport.section.SectionWriter;
import com.foremen.service.gdriveimport.section.UnitOutcome;
import com.foremen.service.gdriveimport.writer.AnnexSectionWriter;
import com.foremen.service.gdriveimport.writer.EstimateSectionWriter;
import com.foremen.service.gdriveimport.writer.RoomsSectionWriter;

/**
 * FOR-05-04b task 4.5 - the ANNEXES section writer against the real schema: after ROOMS, ESTIMATE and the
 * import lifecycle (project {@code ACTIVE}), the active annex blocks of the fixture workbooks become
 * {@code EFFECTIVE} amendments with the lines of the sheet, and the blocks that are not active are only reported.
 *
 * <p>Fixture 1 ({@code lok254}): annex 1 is the only active one; annex 2 (flag FALSE, lines) and annex 4
 * (flag FALSE, sum 3788.95, no lines) are reported as {@code annexSkippedNotActive}. Fixture 2
 * ({@code noakowskiego}): annexes 1 to 3 are active, annex 4 is reported. The date of every block is empty in
 * both files, so the date falls back and is listed as {@code annexWithoutDate}.
 *
 * <p>Repeatability: generator strategy - every test creates its own project and job under the per-instance run id.
 *
 * <p>Validates: Requirements 6.7, 6.8, 6.9, 6.10
 */
class GdriveAnnexWriterIT extends RoomsAutoimportItBase {

    private static final Path FIXTURES = Path.of("src/test/python/gdrive_import/fixtures");

    @Autowired private ScriptRunner scriptRunner;
    @Autowired private GdriveImportJobDao jobDao;
    @Autowired private GdriveImportLockGuard lockGuard;
    @Autowired private RoomsSectionWriter roomsWriter;
    @Autowired private EstimateSectionWriter estimateWriter;
    @Autowired private AnnexSectionWriter annexWriter;
    @Autowired private ImportLifecycleService lifecycle;
    @Autowired private AmendmentService amendmentService;
    @Autowired private AmendmentSigningService amendmentSigningService;
    @Autowired private EstimateAmendmentDao amendmentDao;

    private record Run(long projectId, long jobId, ImportReportBuilder report, SectionContext ctx) {
    }

    private record Section(List<UnitOutcome> outcomes, List<SectionWriter.Checkpoint> checkpoints,
                           AnnexSectionWriter.Plan plan) {
    }

    private Run startActiveProject(String fixture) {
        Path workbook = FIXTURES.resolve(fixture);
        assumeTrue(Files.exists(workbook), "fixture " + fixture + " is missing (run tools/make_fixtures.py)");
        long projectId = createProject("gdrive-4.5");
        long jobId = tx().execute(s -> {
            GdriveImportJobEntity job = new GdriveImportJobEntity();
            job.setProjectId(projectId);
            job.setCreatedById(user("ADMIN").getId());
            job.setFileId("file-" + runId + "-" + projectId);
            job.setFileName("annex-it.xlsx");
            job.setStatus(GdriveImportStatus.RUNNING);
            return jobDao.save(job).getId();
        });
        ParseCache cache = new ParseCache(group -> scriptRunner.run(group, workbook));
        ImportReportBuilder report = new ImportReportBuilder();
        SectionContext ctx = new SectionContext(jobId, projectId, user("ADMIN").getId(), null, cache,
                new SectionProgress(s -> { }, 20), report, () -> false);
        try (GdriveImportLockGuard.Scope ignored = lockGuard.bypass(new ImportContext(jobId, projectId))) {
            RoomsSectionWriter.Plan rooms = roomsWriter.parse(ctx);
            for (int i = 0; i < roomsWriter.total(rooms); i++) {
                roomsWriter.writeUnit(ctx, rooms, i);
            }
            EstimateSectionWriter.Plan estimate = estimateWriter.parse(ctx);
            for (int i = 0; i < estimateWriter.total(estimate); i++) {
                estimateWriter.writeUnit(ctx, estimate, i);
            }
            lifecycle.approveAndActivate(projectId, "Imported offer " + runId);
        }
        // The annex section has its own report part.
        ImportReportBuilder annexReport = new ImportReportBuilder();
        SectionContext annexCtx = new SectionContext(jobId, projectId, user("ADMIN").getId(), null, cache,
                new SectionProgress(s -> { }, 20), annexReport, () -> false);
        return new Run(projectId, jobId, annexReport, annexCtx);
    }

    private Section runAnnexes(Run run) {
        List<UnitOutcome> outcomes = new ArrayList<>();
        try (GdriveImportLockGuard.Scope ignored = lockGuard.bypass(new ImportContext(run.jobId(), run.projectId()))) {
            AnnexSectionWriter.Plan plan = annexWriter.parse(run.ctx());
            for (int i = 0; i < annexWriter.total(plan); i++) {
                outcomes.add(annexWriter.writeUnit(run.ctx(), plan, i));
            }
            return new Section(outcomes, annexWriter.checkpoints(run.ctx(), plan), plan);
        }
    }

    private static SectionWriter.Checkpoint checkpoint(Section s, String code) {
        return s.checkpoints().stream().filter(c -> c.code().equals(code)).findFirst().orElseThrow();
    }

    private List<EstimateAmendmentEntity> amendments(long projectId) {
        return tx().execute(s -> {
            List<EstimateAmendmentEntity> list = amendmentDao.findByProjectIdOrderBySeqNoAsc(projectId);
            list.forEach(a -> {
                a.getLines().size();
                if (a.getSignableDocument() != null) {
                    a.getSignableDocument().getId();
                }
            });
            return list;
        });
    }

    private long count(String table, long projectId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE project_id = ?", Long.class, projectId);
    }

    private List<Annex> annexesOf(Run run) {
        return run.ctx().parse(ParseGroup.DODATKOWE).dataAs(DodatkoweData.class).annexes();
    }

    private static List<String> annexNos(List<Map<String, Object>> entries) {
        return entries.stream().map(e -> String.valueOf(((Map<?, ?>) e.get("params")).get("no"))).toList();
    }

    private static List<Map<String, Object>> list(ImportReport report, String code) {
        return report.lists().getOrDefault(code, List.of());
    }

    @Test
    void fixture1CreatesOnlyTheActiveAnnexAndReportsTheInactiveBlocks() {
        Run run = startActiveProject("lok254.xlsx");
        assertThat(annexesOf(run).stream().filter(a -> Boolean.TRUE.equals(a.active())).map(Annex::no))
                .containsExactly(1);
        long clientNotifications = notifications("CLIENT", null).size();

        Section section = runAnnexes(run);

        assertThat(section.outcomes()).hasSize(1);
        assertThat(section.outcomes().get(0)).isIn(UnitOutcome.SUCCEEDED, UnitOutcome.WARNED);
        List<EstimateAmendmentEntity> amendments = amendments(run.projectId());
        assertThat(amendments).hasSize(1);
        EstimateAmendmentEntity annex = amendments.get(0);
        assertThat(annex.getStatus()).isEqualTo(AmendmentStatus.EFFECTIVE);
        assertThat(annex.getEffectiveDate()).isNotNull();
        assertThat(annex.getSignableDocument()).isNull();
        assertThat(annex.getLines()).isNotEmpty();
        assertThat(count("signable_documents", run.projectId())).isZero();
        assertThat(notifications("CLIENT", null)).hasSize((int) clientNotifications);

        ImportReport report = run.report().build();
        // Annex 2 (lines, flag FALSE) and annex 4 (sum 3788.95, no lines) are reported; the blank 3 and 5 are not.
        List<Map<String, Object>> skipped = list(report, ReportCodes.ANNEX_SKIPPED_NOT_ACTIVE);
        assertThat(annexNos(skipped)).containsExactly("2", "4");
        Map<?, ?> annex4 = (Map<?, ?>) skipped.get(1).get("params");
        assertThat(new BigDecimal(String.valueOf(annex4.get("sum")))).isEqualByComparingTo("3788.95");
        assertThat(list(report, ReportCodes.ANNEX_EMPTY)).isEmpty();
        assertThat(list(report, ReportCodes.ANNEX_WITHOUT_DATE)).hasSize(1);

        assertThat(checkpoint(section, AnnexSectionWriter.CHECKPOINT_CREATED).passed()).isEqualTo(1);
        assertThat(checkpoint(section, AnnexSectionWriter.CHECKPOINT_CREATED).total()).isEqualTo(1);
        assertThat(checkpoint(section, AnnexSectionWriter.CHECKPOINT_SUMS).result()).isEqualTo("PASSED");
        SectionWriter.Checkpoint inactive = checkpoint(section, AnnexSectionWriter.CHECKPOINT_INACTIVE);
        assertThat(inactive.passed()).isEqualTo(2);
        assertThat(inactive.result()).isEqualTo("WARNED");
        SectionWriter.Checkpoint money = checkpoint(section, AnnexSectionWriter.CHECKPOINT_TOTAL);
        assertThat(money.params()).containsKeys("expected", "actual");
    }

    @Test
    void fixture2CreatesAnnexesOneToThree() {
        Run run = startActiveProject("noakowskiego.xlsx");
        assertThat(annexesOf(run).stream().filter(a -> Boolean.TRUE.equals(a.active())).map(Annex::no))
                .containsExactly(1, 2, 3);

        Section section = runAnnexes(run);

        assertThat(section.outcomes()).hasSize(3);
        assertThat(section.outcomes()).doesNotContain(UnitOutcome.SKIPPED);
        List<EstimateAmendmentEntity> amendments = amendments(run.projectId());
        assertThat(amendments).hasSize(3);
        assertThat(amendments).extracting(EstimateAmendmentEntity::getSeqNo).containsExactly(1, 2, 3);
        assertThat(amendments).allSatisfy(a -> {
            assertThat(a.getStatus()).isEqualTo(AmendmentStatus.EFFECTIVE);
            assertThat(a.getEffectiveDate()).isNotNull();
            assertThat(a.getSignableDocument()).isNull();
            assertThat(a.getLines()).isNotEmpty();
        });
        assertThat(count("signable_documents", run.projectId())).isZero();

        ImportReport report = run.report().build();
        assertThat(annexNos(list(report, ReportCodes.ANNEX_SKIPPED_NOT_ACTIVE))).containsExactly("4");
        assertThat(list(report, ReportCodes.ANNEX_WITHOUT_DATE)).hasSize(3);
        // Negative quantities (annex 2: painting walls -79.4): placed as a negative change, or, when the trimmed
        // fixture estimate does not hold the work, listed as unplaced with the quantity - never lost silently.
        long negativeLines = amendments.get(1).getLines().stream()
                .filter(l -> l.getDeltaQuantity().signum() < 0).count();
        long negativeReported = list(report, ReportCodes.UNMATCHED_WORKS).stream()
                .filter(e -> new BigDecimal(String.valueOf(((Map<?, ?>) e.get("params")).get("quantity"))).signum() < 0)
                .count();
        assertThat(negativeLines + negativeReported).isPositive();
        assertThat(amendments.get(1).getLines()).allSatisfy(l -> {
            if (l.getDeltaQuantity().signum() < 0) {
                assertThat(l.getChangeType()).isEqualTo(ChangeType.VOLUME_CHANGE);
                assertThat(l.getExtraUnitPrice().signum()).isPositive();
            }
        });
        assertThat(checkpoint(section, AnnexSectionWriter.CHECKPOINT_CREATED).passed()).isEqualTo(3);
        assertThat(checkpoint(section, AnnexSectionWriter.CHECKPOINT_SUMS).result()).isEqualTo("PASSED");
    }

    @Test
    void importOnlyTransitionAndTheLockGuardRefuseOutsideTheImportScope() {
        Run run = startActiveProject("lok254.xlsx");
        long projectId = run.projectId();

        // Outside the import scope the import-only transition refuses to run.
        Long openId;
        try (GdriveImportLockGuard.Scope ignored = lockGuard.bypass(new ImportContext(run.jobId(), projectId))) {
            openId = amendmentService.create(projectId, "manual " + runId).getId();
            amendmentService.addLines(projectId, List.of(new AddLineRequest(ChangeType.SCHEDULE_CHANGE, null, null,
                    null, null, null, 2, "x", null)));
        }
        assertThatThrownBy(() -> amendmentSigningService.markEffectiveForImport(openId, LocalDate.now()))
                .isInstanceOf(ForemenApiException.class);
        AmendmentStatus status = tx().execute(s -> amendmentDao.findById(openId).orElseThrow().getStatus());
        assertThat(status).isEqualTo(AmendmentStatus.OPEN);

        // While the job runs, a manual annex write is refused by the lock guard (the job is RUNNING here).
        assertThatThrownBy(() -> amendmentService.create(projectId, "manual 2"))
                .isInstanceOf(ForemenApiException.class)
                .hasMessageContaining("error.gdriveImport.locked");
    }
}
