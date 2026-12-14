package com.foremen.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MvcResult;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.gdriveimport.DriveClient;
import com.foremen.service.gdriveimport.GdriveImportDispatcher;
import com.foremen.service.gdriveimport.GdriveImportJobTerminator;
import com.foremen.service.gdriveimport.GdriveImportLockGuard;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.StubDriveClient;
import com.foremen.service.gdriveimport.ai.AiReparseClient;
import com.foremen.service.gdriveimport.ai.StubAiReparseClient;
import com.foremen.service.gdriveimport.section.GdriveImportCoordinator;
import com.foremen.service.gdriveimport.section.SectionWriter;
import com.jayway.jsonpath.JsonPath;

/**
 * FOR-05-04b task 4.14 - the whole pipeline in a real Spring context: the coordinator with every section
 * writer and the real parser scripts, {@link StubDriveClient} serving the sample workbooks and the stub AI
 * client, started through {@code POST /api/projects/import/gdrive}.
 *
 * <p>Fixtures: {@code src/test/python/gdrive_import/fixtures/*.xlsx} (gitignored, regenerate with
 * {@code tools/make_fixtures.py}); tests are skipped when they are missing. They are trimmed to the
 * categories 1-2, so the money checks against the {@code Suma} totals cannot all pass: the expected
 * verdict of both is {@code PARTIAL} or {@code SUCCESS_WITH_WARNINGS}, never {@code SUCCESS}. The real
 * {@code lok254} data also fails the {@code Rozliczenie} totals check.
 *
 * <p>Repeatability: generator strategy - every test starts its own project and job through the API;
 * nothing is shared and no clean-up is needed.
 *
 * <p>Validates: Requirements 3.3, 3.7, 4.3, 7.5, 14.1, 21.2, 22.1
 */
@Import(GdriveImportPipelineItBase.PipelineConfig.class)
@TestPropertySource(properties = {
        "foremen.gdrive-import.drive-stub=true",
        "foremen.gdrive-import.ai-stub=true"
})
abstract class GdriveImportPipelineItBase extends RoomsAutoimportItBase {

    protected static final Path FIXTURES = Path.of("src/test/python/gdrive_import/fixtures");
    /** File ids whose download fails, to test the failure paths. */
    static final Set<String> FAILING_DOWNLOADS = ConcurrentHashMap.newKeySet();
    /** File ids served as garbage instead of a workbook. */
    static final Set<String> CORRUPT_FILES = ConcurrentHashMap.newKeySet();

    /** The stub Drive over the fixture directory, with switches for the failure cases. */
    static class TestStubDriveClient extends StubDriveClient {
        TestStubDriveClient() {
            super("file:" + FIXTURES.toAbsolutePath() + "/*.xlsx");
        }

        @Override
        public void download(String fileId, Path target) {
            if (FAILING_DOWNLOADS.contains(fileId)) {
                throw new ForemenApiException(org.springframework.http.HttpStatus.BAD_GATEWAY,
                        "error.gdrive.unavailable");
            }
            if (CORRUPT_FILES.contains(fileId)) {
                try {
                    Files.writeString(target, "this is not a workbook");
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
                return;
            }
            super.download(fileId, target);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class PipelineConfig {
        /** Overrides the classpath stub of {@code DriveClientConfig} with the fixture directory. */
        @Bean
        @Primary
        DriveClient fixtureDriveClient() {
            return new TestStubDriveClient();
        }
    }

    @Autowired protected ApplicationContext context;
    @Autowired protected GdriveImportCoordinator coordinator;
    @Autowired protected GdriveImportJobTerminator terminator;
    @Autowired protected GdriveImportLockGuard lockGuard;
    @Autowired protected GdriveImportProperties properties;

    protected record Section(String code, String status, Integer total, int done, int succeeded, int warned,
                           int skipped, int failed, String parseMethod, String failureCode,
                           LocalDateTime startedAt, LocalDateTime finishedAt) {
    }

    protected record Finished(long projectId, long jobId, String status, String failureCode,
                            Map<GdriveImportSectionCode, Section> sections, boolean lockedUntilEnd) {
    }

    // ---------------------------------------------------------------- helpers

    protected void requireFixture(String name) {
        assumeTrue(Files.exists(FIXTURES.resolve(name)), "fixture " + name + " is missing (run tools/make_fixtures.py)");
    }

    protected long startJob(String fileId) throws Exception {
        MvcResult r = mockMvc.perform(post("/api/projects/import/gdrive").header("Authorization", bearer("ADMIN"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"fileId\":\"" + fileId + "\",\"projectName\":\"Pipeline " + runId + "\"}")).andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(200);
        return ((Number) JsonPath.read(r.getResponse().getContentAsString(), "$.jobId")).longValue();
    }

    protected long projectOf(long jobId) {
        return jdbc.queryForObject("SELECT project_id FROM gdrive_import_jobs WHERE id = ?", Long.class, jobId);
    }

    protected String jobStatus(long jobId) {
        return jdbc.queryForObject("SELECT status FROM gdrive_import_jobs WHERE id = ?", String.class, jobId);
    }

    /** Waits for the terminal job status and checks, while waiting, that the project stays locked. */
    protected Finished awaitFinished(long jobId) throws Exception {
        long projectId = projectOf(jobId);
        AtomicBoolean lockedUntilEnd = new AtomicBoolean(true);
        long deadline = System.currentTimeMillis() + 240_000;
        while (System.currentTimeMillis() < deadline) {
            boolean locked = lockGuard.isLocked(projectId);
            String status = jobStatus(jobId);
            boolean terminal = Set.of("COMPLETED", "COMPLETED_WITH_WARNINGS", "FAILED", "CANCELLED").contains(status);
            if (!locked && !terminal) {
                lockedUntilEnd.set(false);
            }
            if (terminal) {
                break;
            }
            Thread.sleep(20);
        }
        String status = jobStatus(jobId);
        assertThat(status).as("terminal status of job " + jobId).isIn("COMPLETED", "COMPLETED_WITH_WARNINGS",
                "FAILED", "CANCELLED");
        String failureCode = jdbc.queryForObject("SELECT failure_code FROM gdrive_import_jobs WHERE id = ?",
                String.class, jobId);
        return new Finished(projectId, jobId, status, failureCode, sections(jobId), lockedUntilEnd.get());
    }

    private Map<GdriveImportSectionCode, Section> sections(long jobId) {
        Map<GdriveImportSectionCode, Section> map = new EnumMap<>(GdriveImportSectionCode.class);
        jdbc.query("SELECT code, status, total, done, succeeded, warned, skipped, failed, parse_method, failure_code, "
                + "started_at, finished_at FROM gdrive_import_sections WHERE job_id = ?", rs -> {
            map.put(GdriveImportSectionCode.valueOf(rs.getString("code")), new Section(rs.getString("code"),
                    rs.getString("status"), (Integer) rs.getObject("total"), rs.getInt("done"),
                    rs.getInt("succeeded"), rs.getInt("warned"), rs.getInt("skipped"), rs.getInt("failed"),
                    rs.getString("parse_method"), rs.getString("failure_code"),
                    rs.getObject("started_at", LocalDateTime.class), rs.getObject("finished_at", LocalDateTime.class)));
        }, jobId);
        return map;
    }

    protected String reportJson(long jobId) {
        return jdbc.queryForObject("SELECT report::text FROM gdrive_import_jobs WHERE id = ?", String.class, jobId);
    }

    protected String reportJsonOfProject(long projectId) throws Exception {
        MvcResult r = mockMvc.perform(get("/api/projects/" + projectId + "/import/gdrive/report")
                .header("Authorization", bearer("ADMIN"))).andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(200);
        return r.getResponse().getContentAsString();
    }

    protected static boolean overlap(Section a, Section b) {
        return a.startedAt() != null && b.startedAt() != null && a.finishedAt() != null && b.finishedAt() != null
                && a.startedAt().isBefore(b.finishedAt()) && b.startedAt().isBefore(a.finishedAt());
    }

    protected void assertWholeImport(String fileId, String fixture, java.util.Set<String> verdicts) throws Exception {
        requireFixture(fixture);
        long inviteTokensBefore = jdbc.queryForObject("SELECT COUNT(*) FROM invite_tokens", Long.class);
        long jobId = startJob(fileId);
        long projectId = projectOf(jobId);
        addMember("CLIENT", projectId);
        long clientNotificationsBefore = notifications("CLIENT", null).size();

        Finished f = awaitFinished(jobId);

        // R3.3: the project stays locked until the last section ends, and the lock is lifted after.
        assertThat(f.lockedUntilEnd()).as("project locked while the job is not terminal").isTrue();
        assertThat(lockGuard.isLocked(projectId)).isFalse();
        LocalDateTime lastSectionEnd = f.sections().values().stream().map(Section::finishedAt)
                .max(LocalDateTime::compareTo).orElseThrow();
        LocalDateTime jobFinished = jdbc.queryForObject("SELECT finished_at FROM gdrive_import_jobs WHERE id = ?",
                LocalDateTime.class, jobId);
        assertThat(jobFinished).isAfterOrEqualTo(lastSectionEnd);

        // R21.2: one section per tab group, all terminal, counters close at done == total.
        assertThat(f.sections().keySet()).containsExactlyInAnyOrder(GdriveImportSectionCode.values());
        for (Section s : f.sections().values()) {
            assertThat(s.status()).as(s.code()).isIn("COMPLETED", "COMPLETED_WITH_WARNINGS", "FAILED", "SKIPPED");
            assertThat(s.finishedAt()).as(s.code() + " finished_at").isNotNull();
            if (s.total() != null && !"FAILED".equals(s.status())) {
                assertThat(s.done()).as(s.code() + " done == total").isEqualTo(s.total());
                assertThat(s.succeeded() + s.warned() + s.skipped() + s.failed()).as(s.code() + " split")
                        .isEqualTo(s.done());
            }
            if (s.startedAt() != null && !"PROJECT".equals(s.code()) && !"OFFER".equals(s.code())) {
                // R4.3: every section that owns a sheet group records how it was parsed
                assertThat(s.parseMethod()).as(s.code() + " parse method").isIn("SCRIPT", "AI");
            }
        }
        // the dependencies of design B2 are respected: a section starts after all of them ended
        for (GdriveImportSectionCode code : GdriveImportSectionCode.ordered()) {
            Section s = f.sections().get(code);
            if (s.startedAt() == null) {
                continue;
            }
            for (GdriveImportSectionCode dep : code.dependsOn()) {
                assertThat(f.sections().get(dep).finishedAt()).as(dep + " before " + code)
                        .isBeforeOrEqualTo(s.startedAt());
            }
        }
        // independent sections run in parallel: TEAM, MATERIALS and DELIVERIES start right after PROJECT
        // while the chain ROOMS -> ESTIMATE -> OFFER is still going
        Section chainEnd = f.sections().get(GdriveImportSectionCode.OFFER);
        List<Section> independent = new ArrayList<>(List.of(f.sections().get(GdriveImportSectionCode.TEAM),
                f.sections().get(GdriveImportSectionCode.MATERIALS), f.sections().get(GdriveImportSectionCode.DELIVERIES)));
        assertThat(independent.stream().anyMatch(s -> overlap(s, f.sections().get(GdriveImportSectionCode.ROOMS))
                || overlap(s, f.sections().get(GdriveImportSectionCode.ESTIMATE)) || overlap(s, chainEnd)))
                .as("an independent section overlaps the ROOMS/ESTIMATE/OFFER chain").isTrue();

        // R22.1: the review of the job: verdict, score of the section counters, numbered problems.
        String report = reportJsonOfProject(projectId);
        String verdict = JsonPath.read(report, "$.review.verdict");
        assertThat(verdict).as("verdict of job " + f.status() + " " + f.failureCode() + " " + f.sections().values()).isIn(verdicts);
        int itemsTotal = JsonPath.read(report, "$.review.score.itemsTotal");
        assertThat(itemsTotal).isEqualTo(f.sections().values().stream().mapToInt(s -> s.total() == null ? 0 : s.total()).sum());
        List<Map<String, Object>> problems = JsonPath.read(report, "$.review.problems");
        for (int i = 0; i < problems.size(); i++) {
            assertThat(((Number) problems.get(i).get("no")).intValue()).isEqualTo(i + 1);
        }
        List<Object> checkpoints = JsonPath.read(report, "$.review.checkpoints");
        assertThat(checkpoints).isNotEmpty();

        // R14.1: every section stored its part of the report
        for (GdriveImportSectionCode code : GdriveImportSectionCode.ordered()) {
            if (f.sections().get(code).startedAt() != null) {
                Integer parts = jdbc.queryForObject("SELECT COUNT(*) FROM gdrive_import_sections WHERE job_id = ? "
                        + "AND code = ? AND part IS NOT NULL", Integer.class, jobId, code.name());
                assertThat(parts).as(code + " part").isEqualTo(1);
            }
        }

        // the reconciliation of the Oferta figures with Suma is recorded in the ESTIMATE part (R7.5)
        String estimatePart = jdbc.queryForObject(
                "SELECT part::text FROM gdrive_import_sections WHERE job_id = ? AND code = 'ESTIMATE'", String.class, jobId);
        assertThat(JsonPath.<List<String>>read(estimatePart, "$.validators[*].code")).contains("ofertaVsSumaTotal");
        assertThat(JsonPath.<List<String>>read(estimatePart, "$.parseMethods")).isNotEmpty();

        // the offer section activates the project, but nothing client-facing is produced (R8.6)
        if ("COMPLETED".equals(f.sections().get(GdriveImportSectionCode.OFFER).status())
                || "COMPLETED_WITH_WARNINGS".equals(f.sections().get(GdriveImportSectionCode.OFFER).status())) {
            assertThat(jdbc.queryForObject("SELECT status FROM projects WHERE id = ?", String.class, projectId))
                    .isEqualTo("ACTIVE");
        }
        assertThat(notifications("CLIENT", null)).hasSize((int) clientNotificationsBefore);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM signable_documents WHERE project_id = ?", Long.class,
                projectId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM invite_tokens", Long.class)).isEqualTo(inviteTokensBefore);
        awaitNotifications("ADMIN", "notification.gdriveImport.completed", 1);
        assertThat(reportJson(jobId)).contains("\"review\"");
    }

}
