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
 * the script result unchanged, so the re-parse cannot fix it: {@code ESTIMATE} ends {@code FAILED} with
 * {@code parseMethod=AI}, its dependents are {@code SKIPPED}, the independent sections still run, and the
 * review verdict is {@code FAILED}. The full pipeline on the same workbooks is in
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
    @DisplayName("lok254 with the real validators: ESTIMATE fails on the trimmed workbook, dependents are skipped, verdict FAILED")
    void lok254EssentialMismatchFailsTheJob() throws Exception {
        assertEstimateFails("stub-lok254", "lok254.xlsx");
    }

    @Test
    @DisplayName("noakowskiego with the real validators: ESTIMATE fails on the trimmed workbook, dependents are skipped, verdict FAILED")
    void noakowskiegoEssentialMismatchFailsTheJob() throws Exception {
        assertEstimateFails("stub-noakowskiego", "noakowskiego.xlsx");
    }

    private void assertEstimateFails(String fileId, String fixture) throws Exception {
        requireFixture(fixture);
        long jobId = startJob(fileId);
        Finished f = awaitFinished(jobId);

        assertThat(f.lockedUntilEnd()).isTrue();
        assertThat(lockGuard.isLocked(f.projectId())).isFalse();
        assertThat(f.status()).isEqualTo("FAILED");
        assertThat(f.failureCode()).isEqualTo("error.gdriveImport.parseFailed");
        Section estimate = f.sections().get(GdriveImportSectionCode.ESTIMATE);
        assertThat(estimate.status()).isEqualTo("FAILED");
        assertThat(estimate.parseMethod()).isEqualTo("AI");
        assertThat(estimate.total()).isNull();
        for (GdriveImportSectionCode dependent : List.of(GdriveImportSectionCode.OFFER, GdriveImportSectionCode.SCHEDULE)) {
            assertThat(f.sections().get(dependent).status()).isEqualTo("SKIPPED");
            assertThat(f.sections().get(dependent).failureCode()).isEqualTo("dependencyFailed:ESTIMATE");
        }
        assertThat(f.sections().get(GdriveImportSectionCode.ANNEXES).failureCode()).isEqualTo("dependencyFailed:OFFER");
        assertThat(f.sections().get(GdriveImportSectionCode.WORK_REPORTS).failureCode())
                .isEqualTo("dependencyFailed:SCHEDULE");
        assertThat(f.sections().get(GdriveImportSectionCode.PAYMENTS).failureCode()).isEqualTo("dependencyFailed:OFFER");
        // independent sections are not stopped by the failure
        for (GdriveImportSectionCode independent : List.of(GdriveImportSectionCode.PROJECT, GdriveImportSectionCode.ROOMS,
                GdriveImportSectionCode.TEAM, GdriveImportSectionCode.MATERIALS, GdriveImportSectionCode.DELIVERIES)) {
            Section s = f.sections().get(independent);
            assertThat(s.status()).as(independent.name()).isIn("COMPLETED", "COMPLETED_WITH_WARNINGS");
            if (s.total() != null) {
                assertThat(s.done()).as(independent + " done == total").isEqualTo(s.total());
            }
        }
        // the failed validators are in the part of ESTIMATE (reconciliation of the Oferta figures with Suma)
        String part = jdbc.queryForObject(
                "SELECT part::text FROM gdrive_import_sections WHERE job_id = ? AND code = 'ESTIMATE'", String.class, jobId);
        List<String> failedValidators = JsonPath.read(part, "$.validators[?(@.result == 'FAIL')].code");
        assertThat(failedValidators).contains("ofertaVsSumaCategories", "ofertaVsSumaTotal");
        assertThat(JsonPath.<List<String>>read(part, "$.parseMethods")).containsExactly("AI");

        String report = reportJsonOfProject(f.projectId());
        assertThat(JsonPath.<String>read(report, "$.review.verdict")).isEqualTo("FAILED");
        List<Map<String, Object>> problems = JsonPath.read(report, "$.review.problems");
        assertThat(problems).isNotEmpty();
        for (int i = 0; i < problems.size(); i++) {
            assertThat(((Number) problems.get(i).get("no")).intValue()).isEqualTo(i + 1);
        }
        awaitNotifications("ADMIN", "notification.gdriveImport.failed", 1);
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
