package com.foremen.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.foremen.dao.EstimateDao;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.OfferDao;
import com.foremen.dao.model.EstimateStatus;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.GdriveImportStatus;
import com.foremen.dao.model.OfferEntity;
import com.foremen.dao.model.OfferStatus;
import com.foremen.dao.model.ProjectStatus;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.OfferService;
import com.foremen.service.ProjectActivationService;
import com.foremen.service.gdriveimport.GdriveImportLockGuard;
import com.foremen.service.gdriveimport.ImportContext;
import com.foremen.service.gdriveimport.ImportLifecycleService;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.report.ImportReportBuilder;
import com.foremen.service.gdriveimport.script.ScriptRunner;
import com.foremen.service.gdriveimport.section.ParseCache;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionProgress;
import com.foremen.service.gdriveimport.section.SectionWriter;
import com.foremen.service.gdriveimport.section.UnitOutcome;
import com.foremen.service.gdriveimport.writer.EstimateSectionWriter;
import com.foremen.service.gdriveimport.writer.OfferSectionWriter;
import com.foremen.service.gdriveimport.writer.RoomsSectionWriter;

/**
 * FOR-05-04b task 4.4 - the OFFER section and the import-mode lifecycle against the real schema: after the
 * ROOMS and ESTIMATE sections of a fixture workbook, the offer is created imported and {@code APPROVED}, the
 * project goes {@code APPROVED} then {@code ACTIVE}, and nothing client-facing is produced (no notification to
 * a project client, no signable document). Outside the import scope the new entry points refuse to run.
 *
 * <p>Repeatability: generator strategy - every test creates its own project and job under the per-instance run id.
 *
 * <p>Validates: Requirements 6.6
 */
class GdriveOfferLifecycleIT extends RoomsAutoimportItBase {

    private static final Path FIXTURE = Path.of("src/test/python/gdrive_import/fixtures/lok254.xlsx");

    @Autowired private ScriptRunner scriptRunner;
    @Autowired private GdriveImportJobDao jobDao;
    @Autowired private GdriveImportLockGuard lockGuard;
    @Autowired private RoomsSectionWriter roomsWriter;
    @Autowired private EstimateSectionWriter estimateWriter;
    @Autowired private OfferSectionWriter offerWriter;
    @Autowired private ImportLifecycleService lifecycle;
    @Autowired private OfferService offerService;
    @Autowired private ProjectActivationService activationService;
    @Autowired private OfferDao offerDao;
    @Autowired private EstimateDao estimateDao;

    private record Run(long projectId, long jobId, SectionContext ctx) {
    }

    private Run startWithEstimate() {
        assumeTrue(Files.exists(FIXTURE), "fixture is missing (run tools/make_fixtures.py)");
        long projectId = createProject("gdrive-4.4");
        long jobId = tx().execute(s -> {
            GdriveImportJobEntity job = new GdriveImportJobEntity();
            job.setProjectId(projectId);
            job.setCreatedById(user("ADMIN").getId());
            job.setFileId("file-" + runId + "-" + projectId);
            job.setFileName("offer-it.xlsx");
            job.setStatus(GdriveImportStatus.RUNNING);
            return jobDao.save(job).getId();
        });
        ParseCache cache = new ParseCache(group -> scriptRunner.run(group, FIXTURE));
        SectionContext ctx = new SectionContext(jobId, projectId, user("ADMIN").getId(), null, cache,
                new SectionProgress(s -> { }, 20), new ImportReportBuilder(), () -> false);
        try (GdriveImportLockGuard.Scope ignored = lockGuard.bypass(new ImportContext(jobId, projectId))) {
            RoomsSectionWriter.Plan rooms = roomsWriter.parse(ctx);
            for (int i = 0; i < roomsWriter.total(rooms); i++) {
                roomsWriter.writeUnit(ctx, rooms, i);
            }
            EstimateSectionWriter.Plan estimate = estimateWriter.parse(ctx);
            for (int i = 0; i < estimateWriter.total(estimate); i++) {
                estimateWriter.writeUnit(ctx, estimate, i);
            }
        }
        return new Run(projectId, jobId, ctx);
    }

    private long count(String table, long projectId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE project_id = ?", Long.class, projectId);
    }

    @Test
    void offerSectionApprovesTheOfferAndActivatesTheProjectWithoutClientSideEffects() {
        Run run = startWithEstimate();
        addMember("CLIENT", run.projectId());
        long clientNotificationsBefore = notifications("CLIENT", null).size();
        assertThat(projectStatus(run.projectId())).isEqualTo(ProjectStatus.DRAFT);

        List<UnitOutcome> outcomes = new java.util.ArrayList<>();
        List<SectionWriter.Checkpoint> checkpoints;
        try (GdriveImportLockGuard.Scope ignored = lockGuard.bypass(new ImportContext(run.jobId(), run.projectId()))) {
            OfferSectionWriter.Plan plan = offerWriter.parse(run.ctx());
            assertThat(offerWriter.total(plan)).isEqualTo(2);
            outcomes.add(offerWriter.writeUnit(run.ctx(), plan, 0));
            assertThat(projectStatus(run.projectId())).isEqualTo(ProjectStatus.APPROVED);
            outcomes.add(offerWriter.writeUnit(run.ctx(), plan, 1));
            checkpoints = offerWriter.checkpoints(run.ctx(), plan);
        }

        assertThat(outcomes).containsExactly(UnitOutcome.SUCCEEDED, UnitOutcome.SUCCEEDED);
        assertThat(projectStatus(run.projectId())).isEqualTo(ProjectStatus.ACTIVE);
        List<OfferEntity> offers = tx().execute(s -> offerDao.findByProjectIdOrderByIdAsc(run.projectId()));
        assertThat(offers).hasSize(1);
        OfferEntity offer = offers.get(0);
        assertThat(offer.getStatus()).isEqualTo(OfferStatus.APPROVED);
        assertThat(offer.isImported()).isTrue();
        assertThat(offer.getApprovedRevision()).isEqualTo(offer.getRevision());
        assertThat(offer.getSnapshot()).isNotNull();
        assertThat(offer.getTotalNet().signum()).isPositive();
        // The estimate is locked by the activation event, as for a normal activation.
        EstimateStatus estimateStatus = tx().execute(
                s -> estimateDao.findByProjectId(run.projectId()).orElseThrow().getStatus());
        assertThat(estimateStatus).isEqualTo(EstimateStatus.SIGNED);

        // Nothing client-facing: no notification to the project client, no signing document.
        assertThat(notifications("CLIENT", null)).hasSize((int) clientNotificationsBefore);
        assertThat(count("signable_documents", run.projectId())).isZero();

        assertThat(checkpoints).extracting(SectionWriter.Checkpoint::code)
                .containsExactly("offerCreated", "offerApproved", "projectActive");
        assertThat(checkpoints).allSatisfy(c -> {
            assertThat(c.result()).isEqualTo("PASSED");
            assertThat(c.passed()).isEqualTo(1);
            assertThat(c.total()).isEqualTo(1);
        });
    }

    @Test
    void lifecycleServiceRunsTheWholeSequenceInOneCall() {
        Run run = startWithEstimate();
        ImportLifecycleService.Result result;
        try (GdriveImportLockGuard.Scope ignored = lockGuard.bypass(new ImportContext(run.jobId(), run.projectId()))) {
            result = lifecycle.approveAndActivate(run.projectId(), "Imported offer " + runId);
        }
        assertThat(result.projectStatus()).isEqualTo(ProjectStatus.ACTIVE);
        OfferEntity offer = tx().execute(s -> offerDao.findById(result.offerId()).orElseThrow());
        assertThat(offer.getName()).isEqualTo("Imported offer " + runId);
        assertThat(offer.getStatus()).isEqualTo(OfferStatus.APPROVED);
        assertThat(count("signable_documents", run.projectId())).isZero();
    }

    @Test
    void importOnlyEntryPointsRefuseToRunOutsideTheImportScope() {
        Run run = startWithEstimate();

        assertThatThrownBy(() -> offerService.prepareApprovedForImport(run.projectId(), null))
                .isInstanceOf(ForemenApiException.class)
                .hasMessageContaining("error.offer.illegal.transition");
        assertThatThrownBy(() -> activationService.activateForImport(run.projectId()))
                .isInstanceOf(ForemenApiException.class)
                .hasMessageContaining("error.project.status.illegalTransition");

        List<OfferEntity> offers = tx().execute(s -> offerDao.findByProjectIdOrderByIdAsc(run.projectId()));
        assertThat(offers).isEmpty();
        assertThat(projectStatus(run.projectId())).isEqualTo(ProjectStatus.DRAFT);
    }

    private ProjectStatus projectStatus(long projectId) {
        return tx().execute(s -> projectDao.findById(projectId).orElseThrow().getStatus());
    }
}
