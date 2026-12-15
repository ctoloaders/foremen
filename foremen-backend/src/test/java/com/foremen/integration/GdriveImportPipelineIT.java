package com.foremen.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MvcResult;

import com.foremen.service.gdriveimport.DriveClient;
import com.foremen.service.gdriveimport.GdriveImportDispatcher;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.ai.AiReparseClient;
import com.foremen.service.gdriveimport.ai.StubAiReparseClient;
import com.foremen.service.gdriveimport.section.GdriveImportCoordinator;
import com.foremen.service.gdriveimport.section.SectionWriter;
import com.jayway.jsonpath.JsonPath;

/**
 * FOR-05-04b task 4.14 - the pipeline with the default tolerances, in a real Spring context: wiring of the
 * coordinator, executors, review publisher and stub clients, and the failure and cancel cases.
 *
 * <p>The sample workbooks are trimmed to the categories 1-2 of {@code Oferta}, while {@code Suma} keeps all
 * ten, so the essential check {@code Oferta} against {@code Suma} fails on both. The stub AI client returns
 * the script result unchanged, so the re-parse cannot fix it. Since FOR-05-04c (Requirement 24.1) that total
 * conflict pauses {@code ESTIMATE} for a user decision instead of failing it; the answer paths are in
 * {@link GdriveImportDecisionPauseIT}. The full pipeline on the same workbooks is in
 * {@link GdriveImportPipelineFullIT} (money tolerance widened).
 *
 * <p>Repeatability: generator strategy - every test starts its own project and job through the API.
 *
 * <p>Validates: Requirements 3.3, 3.7, 4.3, 7.5, 14.1, 21.2, 22.1
 */
class GdriveImportPipelineIT extends GdriveImportPipelineItBase {

    // ---------------------------------------------------------------- wiring

    @Test
    @DisplayName("the Spring context wires the coordinator, the executors, the review publisher and the stub clients")
    @SuppressWarnings("unchecked")
    void contextWiring() {
        Map<GdriveImportSectionCode, SectionWriter<?>> writers =
                (Map<GdriveImportSectionCode, SectionWriter<?>>) ReflectionTestUtils.getField(coordinator, "writers");
        assertThat(writers).isNotNull();
        assertThat(writers.keySet()).containsExactlyInAnyOrder(GdriveImportSectionCode.values());
        writers.forEach((code, writer) -> assertThat(writer.code()).isEqualTo(code));

        assertThat(context.getBeansOfType(GdriveImportDispatcher.class).values()).containsExactly(coordinator);
        assertThat(ReflectionTestUtils.getField(terminator, "reviewPublisher")).isNotNull();
        assertThat(context.getBean("gdriveImportTaskExecutor")).isNotNull();
        assertThat(context.getBean("gdriveImportSectionExecutor")).isNotNull();
        assertThat(properties.sectionPoolSize()).isGreaterThanOrEqualTo(2);
        assertThat(context.getBean(AiReparseClient.class)).isInstanceOf(StubAiReparseClient.class);
        assertThat(context.getBean(DriveClient.class)).isInstanceOf(TestStubDriveClient.class);
        assertThat(lockGuard).isNotNull();
    }

    @Test
    @DisplayName("lok254 with the real validators: the Oferta/Suma total conflict pauses ESTIMATE for a decision, cancel ends it")
    void lok254TotalConflictPausesAndCancelEndsTheJob() throws Exception {
        assertEstimatePausesThenCancel("stub-lok254", "lok254.xlsx");
    }

    @Test
    @DisplayName("noakowskiego with the real validators: the Oferta/Suma total conflict pauses ESTIMATE for a decision, cancel ends it")
    void noakowskiegoTotalConflictPausesAndCancelEndsTheJob() throws Exception {
        assertEstimatePausesThenCancel("stub-noakowskiego", "noakowskiego.xlsx");
    }

    /**
     * FOR-05-04c (Requirements 24.1, 24.2, 24.5, 24.6): the trimmed workbooks fail {@code ofertaVsSumaTotal}
     * (and the categories), which is a question for the user, not a parse failure. The job pauses with
     * {@code ESTIMATE} awaiting the decision, its dependents waiting and the independent sections done; cancel
     * expires the decision, ends the paused section {@code CANCELLED}, skips the waiting ones and lifts the lock.
     */
    private void assertEstimatePausesThenCancel(String fileId, String fixture) throws Exception {
        requireFixture(fixture);
        long jobId = startJob(fileId);
        long projectId = projectOf(jobId);
        awaitJobStatus(jobId, "AWAITING_DECISION");

        Map<String, String> paused = sectionStatuses(jobId);
        assertThat(paused.get("ESTIMATE")).isEqualTo("AWAITING_DECISION");
        for (String dependent : List.of("OFFER", "ANNEXES", "PAYMENTS", "SCHEDULE", "WORK_REPORTS")) {
            assertThat(paused.get(dependent)).as(dependent).isEqualTo("WAITING");
        }
        for (String independent : List.of("PROJECT", "ROOMS", "TEAM", "MATERIALS", "DELIVERIES")) {
            assertThat(paused.get(independent)).as(independent).isIn("COMPLETED", "COMPLETED_WITH_WARNINGS");
        }
        assertThat(lockGuard.isLocked(projectId)).as("a paused job keeps the project lock").isTrue();
        assertThat(jdbc.queryForList("SELECT decision_code FROM gdrive_import_decisions WHERE job_id = ? "
                + "AND status = 'PENDING'", String.class, jobId)).containsExactly("ESTIMATE_TOTAL");

        MvcResult cancel = mockMvc.perform(post("/api/projects/" + projectId + "/import/gdrive/cancel")
                .header("Authorization", bearer("ADMIN"))).andReturn();
        assertThat(cancel.getResponse().getStatus()).isEqualTo(204);
        Finished f = awaitFinished(jobId);

        assertThat(f.status()).isEqualTo("CANCELLED");
        assertThat(f.sections().get(GdriveImportSectionCode.ESTIMATE).status()).isEqualTo("CANCELLED");
        assertThat(f.sections().get(GdriveImportSectionCode.OFFER).status()).isEqualTo("SKIPPED");
        assertThat(jdbc.queryForList("SELECT status FROM gdrive_import_decisions WHERE job_id = ?", String.class,
                jobId)).containsExactly("EXPIRED");
        assertThat(lockGuard.isLocked(projectId)).isFalse();
        assertThat(JsonPath.<String>read(reportJsonOfProject(projectId), "$.review.verdict")).isEqualTo("CANCELLED");
    }

    // ---------------------------------------------------------------- failure and cancel

    @Test
    @DisplayName("a workbook that cannot be downloaded fails the job with downloadFailed and lifts the lock")
    void downloadFailureFailsTheJob() throws Exception {
        requireFixture("lok254.xlsx");
        long jobId;
        FAILING_DOWNLOADS.add("stub-lok254");
        try {
            jobId = startJob("stub-lok254");
            Finished f = awaitFinished(jobId);
            assertThat(f.status()).isEqualTo("FAILED");
            assertThat(f.failureCode()).isEqualTo(GdriveImportCoordinator.DOWNLOAD_FAILED);
            assertThat(f.sections().values()).allMatch(s -> "SKIPPED".equals(s.status()));
            assertThat(lockGuard.isLocked(f.projectId())).isFalse();
            assertThat(f.lockedUntilEnd()).isTrue();
            awaitNotifications("ADMIN", "notification.gdriveImport.failed", 1);
        } finally {
            FAILING_DOWNLOADS.remove("stub-lok254");
        }
    }

    @Test
    @DisplayName("a file that is not a workbook fails the essential sections, skips their dependents and fails the job")
    void corruptWorkbookFailsTheJobAndSkipsDependents() throws Exception {
        requireFixture("lok254.xlsx");
        CORRUPT_FILES.add("stub-lok254");
        try {
            long jobId = startJob("stub-lok254");
            Finished f = awaitFinished(jobId);
            assertThat(f.status()).isEqualTo("FAILED");
            assertThat(f.sections().get(GdriveImportSectionCode.ROOMS).status()).isEqualTo("FAILED");
            Section estimate = f.sections().get(GdriveImportSectionCode.ESTIMATE);
            assertThat(estimate.status()).isEqualTo("SKIPPED");
            assertThat(estimate.failureCode()).isEqualTo("dependencyFailed:ROOMS");
            assertThat(f.sections().get(GdriveImportSectionCode.OFFER).status()).isEqualTo("SKIPPED");
            assertThat(f.sections().get(GdriveImportSectionCode.SCHEDULE).status()).isEqualTo("SKIPPED");
            assertThat(f.lockedUntilEnd()).isTrue();
            assertThat(lockGuard.isLocked(f.projectId())).isFalse();
            assertThat(reportJson(jobId)).contains("\"review\"");
            assertThat(JsonPath.<String>read(reportJsonOfProject(f.projectId()), "$.review.verdict")).isEqualTo("FAILED");
        } finally {
            CORRUPT_FILES.remove("stub-lok254");
        }
    }

    @Test
    @DisplayName("cancel right after the start ends the job CANCELLED, no section is left open, the lock is lifted")
    void cancelEndsTheJob() throws Exception {
        requireFixture("lok254.xlsx");
        long jobId = startJob("stub-lok254");
        long projectId = projectOf(jobId);
        MvcResult cancel = mockMvc.perform(post("/api/projects/" + projectId + "/import/gdrive/cancel")
                .header("Authorization", bearer("ADMIN"))).andReturn();
        assertThat(cancel.getResponse().getStatus()).isEqualTo(204);

        Finished f = awaitFinished(jobId);

        assertThat(f.status()).isEqualTo("CANCELLED");
        assertThat(f.sections().values()).allMatch(s -> Set.of("COMPLETED", "COMPLETED_WITH_WARNINGS", "SKIPPED",
                "CANCELLED", "FAILED").contains(s.status()));
        assertThat(f.sections().values().stream().filter(s -> "SKIPPED".equals(s.status())).count()).isPositive();
        assertThat(lockGuard.isLocked(projectId)).isFalse();
        assertThat(JsonPath.<String>read(reportJsonOfProject(projectId), "$.review.verdict")).isEqualTo("CANCELLED");
        assertThat(notifications("ADMIN", "notification.gdriveImport.completed")
                .stream().filter(n -> n.getDeepLink() != null && n.getDeepLink().endsWith("/" + projectId))).isEmpty();
    }
}
