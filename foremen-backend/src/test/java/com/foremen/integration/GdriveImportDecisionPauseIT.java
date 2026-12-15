package com.foremen.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.GdriveImportSectionDao;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.GdriveImportMode;
import com.foremen.dao.model.GdriveImportSectionEntity;
import com.foremen.dao.model.GdriveImportSectionStage;
import com.foremen.dao.model.GdriveImportSectionStatus;
import com.foremen.dao.model.GdriveImportStatus;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.GdriveImportSweepService;
import com.jayway.jsonpath.JsonPath;

/**
 * FOR-05-04c task 21.8 - the decision pause end to end through the controllers, on the real schema over the
 * stub Drive and stub AI pipeline with the default tolerances.
 *
 * <p>Workbooks: {@code lok254.xlsx} is a money-total conflict (the trimmed {@code Oferta} against {@code Suma},
 * decision {@code ESTIMATE_TOTAL}). {@code lok254-area} is the same workbook with the {@code Wymiary} floor-area
 * total {@code P2} raised by 10 m2 (rooms 20.69 + 12.65 + 6.04 = 39.38 against 49.38, decision
 * {@code FLOOR_AREA}); it is generated into a temp file by the test and served by the stub Drive.
 *
 * <p>Context rebuild: the coordinator keeps no state for a paused job (its run ended with the last task), and
 * an answer dispatches a fresh run that reads the job from the database. The tests pass the restart recovery
 * ({@link GdriveImportSweepService#onStartup()}) between the pause and the answer, which is what a new
 * process does at start; a second Spring context is not built inside one test.
 *
 * <p>Repeatability: generator strategy - every test creates its own projects and jobs under the per-instance
 * run id; nothing is shared and no clean-up is needed.
 *
 * <p>Validates: Requirements 24.1, 24.2, 24.5, 24.6, 24.7, 24.10, 24.12, 24.13, 24.15, 25.2, 25.3, 25.4, 25.5,
 * 25.10, 25.11
 */
class GdriveImportDecisionPauseIT extends GdriveImportPipelineItBase {

    private static final String TOTAL_FILE = "stub-lok254";
    private static final String AREA_FILE = "stub-lok254-area";
    private static final String FIXTURE = "lok254.xlsx";

    @Autowired private GdriveImportSweepService sweep;
    @Autowired private GdriveImportJobDao jobDao;
    @Autowired private GdriveImportSectionDao sectionDao;

    // ---------------------------------------------------------------- helpers

    /** Generates {@code lok254-area.xlsx} once: {@code Wymiary!P2} (floor-area sum) 39.38 becomes 49.38. */
    private void requireAreaConflictFile() throws Exception {
        requireFixture(FIXTURE);
        if (EXTRA_FILES.containsKey(AREA_FILE)) {
            return;
        }
        Path dir = Files.createTempDirectory("gdrive-decision-it");
        Path out = dir.resolve("lok254-area.xlsx");
        try (InputStream in = Files.newInputStream(FIXTURES.resolve(FIXTURE));
             XSSFWorkbook wb = new XSSFWorkbook(in);
             OutputStream os = Files.newOutputStream(out)) {
            var cell = wb.getSheet("Wymiary").getRow(1).getCell(15); // P2
            assertThat(cell.getNumericCellValue()).isEqualTo(39.38);
            cell.setCellValue(49.38);
            wb.write(os);
        }
        EXTRA_FILES.put(AREA_FILE, out);
    }

    private MvcResult currentJob(long projectId) throws Exception {
        return mockMvc.perform(get("/api/projects/" + projectId + "/import/gdrive/current")
                .header("Authorization", bearer("ADMIN"))).andReturn();
    }

    /** The single pending decision of the project's job, from {@code GET current}: id, code, candidate codes. */
    private record Pending(long id, String code, String section, String recommended, List<String> candidates) {
    }

    private Pending pending(long projectId) throws Exception {
        String body = currentJob(projectId).getResponse().getContentAsString();
        List<Map<String, Object>> list = JsonPath.read(body, "$.pendingDecisions");
        assertThat(list).as(body).hasSize(1);
        Map<String, Object> d = list.get(0);
        List<String> codes = JsonPath.read(body, "$.pendingDecisions[0].candidates[*].code");
        return new Pending(((Number) d.get("id")).longValue(), (String) d.get("code"), (String) d.get("section"),
                (String) d.get("recommendedCode"), codes);
    }

    private MvcResult answer(long projectId, long decisionId, String choice) throws Exception {
        return mockMvc.perform(post("/api/projects/" + projectId + "/import/gdrive/decisions/" + decisionId)
                .header("Authorization", bearer("ADMIN")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"choice\":\"" + choice + "\"}")).andReturn();
    }

    private void answerOk(long projectId, Pending p, String choice) throws Exception {
        MvcResult r = answer(projectId, p.id(), choice);
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(200);
    }

    /** A candidate other than the recommendation, so the run proves the choice changes no data. */
    private static String other(Pending p) {
        return p.candidates().stream().filter(c -> !c.equals(p.recommended())).findFirst().orElse(p.recommended());
    }

    private String sectionPart(long jobId, String code) {
        return jdbc.queryForObject("SELECT part::text FROM gdrive_import_sections WHERE job_id = ? AND code = ?",
                String.class, jobId, code);
    }

    private record RoomRow(long id, String label, BigDecimal floorArea) {
    }

    private List<RoomRow> rooms(long projectId) {
        return jdbc.query("SELECT id, label, floor_area FROM rooms WHERE project_id = ? ORDER BY label",
                (rs, i) -> new RoomRow(rs.getLong("id"), rs.getString("label"), rs.getBigDecimal("floor_area")),
                projectId);
    }

    /** Line number, quantity, unit price and net value of the project's estimate lines (no ids). */
    private List<String> lineFigures(long projectId) {
        return jdbc.query("SELECT l.line_no, l.quantity, l.unit_price, l.value_net FROM estimate_lines l "
                        + "JOIN estimates e ON e.id = l.estimate_id WHERE e.project_id = ? "
                        + "ORDER BY l.line_no, l.quantity, l.unit_price",
                (rs, i) -> rs.getObject(1) + "|" + rs.getBigDecimal(2).stripTrailingZeros().toPlainString() + "|"
                        + rs.getBigDecimal(3).stripTrailingZeros().toPlainString() + "|"
                        + rs.getBigDecimal(4).stripTrailingZeros().toPlainString(), projectId);
    }

    private List<Long> lineIds(long projectId) {
        return jdbc.queryForList("SELECT l.id FROM estimate_lines l JOIN estimates e ON e.id = l.estimate_id "
                + "WHERE e.project_id = ? ORDER BY l.id", Long.class, projectId);
    }

    private List<String> roomFigures(long projectId) {
        return rooms(projectId).stream()
                .map(r -> r.label() + "|" + (r.floorArea() == null ? null : r.floorArea().stripTrailingZeros()))
                .toList();
    }

    /** A project with a stored source file and a completed {@code PROJECT} section, so ROOMS may be imported. */
    private long baselineProject(String fileId) {
        long projectId = createProject("gdrive-21.8");
        tx().executeWithoutResult(s -> {
            projectDao.updateSourceFile(projectId, fileId, FIXTURE);
            GdriveImportJobEntity job = new GdriveImportJobEntity();
            job.setProjectId(projectId);
            job.setCreatedById(user("ADMIN").getId());
            job.setFileId(fileId);
            job.setFileName(FIXTURE);
            job.setStatus(GdriveImportStatus.COMPLETED);
            job.setEffectiveMode(GdriveImportMode.INITIAL_IMPORT);
            job.setFinishedAt(LocalDateTime.now().minusMinutes(5));
            job = jobDao.save(job);
            GdriveImportSectionEntity section = new GdriveImportSectionEntity();
            section.setJobId(job.getId());
            section.setCode(GdriveImportSectionCode.PROJECT.name());
            section.setStatus(GdriveImportSectionStatus.COMPLETED);
            section.setStage(GdriveImportSectionStage.COMPLETED);
            sectionDao.save(section);
        });
        return projectId;
    }

    private long sectionAction(long projectId, String mode, String section) throws Exception {
        MvcResult r = mockMvc.perform(post("/api/projects/" + projectId + "/import/gdrive/sections")
                .header("Authorization", bearer("ADMIN")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\":\"" + mode + "\",\"sections\":[\"" + section + "\"]}")).andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(200);
        return ((Number) JsonPath.read(r.getResponse().getContentAsString(), "$.jobId")).longValue();
    }

    // ---------------------------------------------------------------- money-total conflict

    @Test
    @DisplayName("ESTIMATE_TOTAL: pause, refused answers, restart and timeout sweeps keep the job, one of two concurrent answers wins, the choice changes no line")
    void moneyTotalConflictPausesAndResumesThroughTheController() throws Exception {
        requireFixture(FIXTURE);
        // two projects on the same workbook, answered with different candidates
        long jobA = startJob(TOTAL_FILE);
        long jobB = startJob(TOTAL_FILE);
        long projectA = projectOf(jobA);
        long projectB = projectOf(jobB);
        awaitJobStatus(jobA, "AWAITING_DECISION");
        awaitJobStatus(jobB, "AWAITING_DECISION");

        // R24.2, 24.5, 24.12: ESTIMATE waits, dependents wait, independent sections ran to the end
        Map<String, String> paused = sectionStatuses(jobA);
        assertThat(paused.get("ESTIMATE")).isEqualTo("AWAITING_DECISION");
        assertThat(paused.get("OFFER")).isEqualTo("WAITING");
        assertThat(paused.get("SCHEDULE")).isEqualTo("WAITING");
        for (String independent : List.of("PROJECT", "ROOMS", "TEAM", "MATERIALS")) {
            assertThat(paused.get(independent)).as(independent).isIn("COMPLETED", "COMPLETED_WITH_WARNINGS");
        }
        assertThat(lineIds(projectA)).as("nothing written before the answer").isEmpty();
        Pending pa = pending(projectA);
        assertThat(pa.code()).isEqualTo("ESTIMATE_TOTAL");
        assertThat(pa.section()).isEqualTo("ESTIMATE");
        assertThat(pa.candidates()).contains(pa.recommended()).hasSizeGreaterThan(1);

        // R25.2: invalid choice, wrong project
        MvcResult invalid = answer(projectA, pa.id(), "NOT_A_CANDIDATE");
        assertThat(invalid.getResponse().getStatus()).isEqualTo(400);
        assertThat(invalid.getResponse().getContentAsString()).contains("decisionChoiceInvalid");
        MvcResult wrongProject = answer(projectB, pa.id(), pa.recommended());
        assertThat(wrongProject.getResponse().getStatus()).isEqualTo(409);
        assertThat(wrongProject.getResponse().getContentAsString()).contains("decisionNotPending");

        // R24.7, 24.15: the restart recovery and a decision sweep within the timeout leave the paused jobs
        sweep.onStartup();
        assertThat(sweep.failDecisionTimedOut(Instant.now().minus(properties.decisionTimeout()))).isZero();
        assertThat(jobStatus(jobA)).isEqualTo("AWAITING_DECISION");
        assertThat(jobStatus(jobB)).isEqualTo("AWAITING_DECISION");

        // R25.3: two concurrent answers, exactly one wins
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> answers = new ArrayList<>();
        try {
            for (int i = 0; i < 2; i++) {
                Callable<Integer> call = () -> {
                    go.await();
                    return answer(projectA, pa.id(), pa.recommended()).getResponse().getStatus();
                };
                answers.add(pool.submit(call));
            }
            go.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> f : answers) {
                statuses.add(f.get());
            }
            assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        } finally {
            pool.shutdownNow();
        }
        Pending pb = pending(projectB);
        answerOk(projectB, pb, other(pb));

        Finished a = awaitFinished(jobA);
        Finished b = awaitFinished(jobB);
        // R25.3: a second answer after the end is refused
        assertThat(answer(projectA, pa.id(), pa.recommended()).getResponse().getStatus()).isEqualTo(409);

        for (Finished f : List.of(a, b)) {
            assertThat(f.status()).isIn("COMPLETED", "COMPLETED_WITH_WARNINGS");
            assertThat(f.sections().get(GdriveImportSectionCode.ESTIMATE).status()).startsWith("COMPLETED");
            assertThat(f.lockedUntilEnd()).isTrue();
            assertThat(lockGuard.isLocked(f.projectId())).isFalse();
            // R25.4, 25.5: the decision is resolved by the user and the remaining difference is reported
            assertThat(jdbc.queryForObject("SELECT status || '|' || resolution_method FROM gdrive_import_decisions "
                    + "WHERE job_id = ?", String.class, f.jobId())).isEqualTo("RESOLVED|USER");
            assertThat(sectionPart(f.jobId(), "ESTIMATE")).contains("decidedByUser");
        }
        assertThat(jdbc.queryForObject("SELECT chosen_code FROM gdrive_import_decisions WHERE job_id = ?",
                String.class, jobA)).isEqualTo(pa.recommended());
        // the recommendation (the lines sum) leaves no difference; another choice is reported with it
        String partA = sectionPart(jobA, "ESTIMATE");
        String partB = sectionPart(jobB, "ESTIMATE");
        assertThat(JsonPath.<Map<String, Object>>read(partA, "$.lists")).doesNotContainKey("estimateTotalDecided");
        assertThat(other(pb)).isNotEqualTo(pb.recommended());
        List<Map<String, Object>> decided = JsonPath.read(partB, "$.lists.estimateTotalDecided");
        assertThat(decided).hasSize(1);
        assertThat(decided.get(0).toString()).contains("chosenCode=" + other(pb)).contains("difference");
        // R25.5, 25.11: the chosen sum is a reference only, lines and prices are the same for either choice
        assertThat(lineFigures(projectA)).isNotEmpty().isEqualTo(lineFigures(projectB));
        assertThat(roomFigures(projectA)).isEqualTo(roomFigures(projectB));
    }

    // ---------------------------------------------------------------- floor-area conflict, two pauses

    @Test
    @DisplayName("FLOOR_AREA then ESTIMATE_TOTAL: two sequential pauses of one job, rooms keep their parsed areas")
    void floorAreaThenEstimateTotalPauseOneAfterTheOther() throws Exception {
        requireAreaConflictFile();
        long jobId = startJob(AREA_FILE);
        long projectId = projectOf(jobId);

        awaitJobStatus(jobId, "AWAITING_DECISION");
        Map<String, String> first = sectionStatuses(jobId);
        assertThat(first.get("ROOMS")).isEqualTo("AWAITING_DECISION");
        assertThat(first.get("ESTIMATE")).as("depends on ROOMS").isEqualTo("WAITING");
        assertThat(first.get("TEAM")).isIn("COMPLETED", "COMPLETED_WITH_WARNINGS");
        assertThat(rooms(projectId)).as("no room before the answer").isEmpty();
        Pending area = pending(projectId);
        assertThat(area.code()).isEqualTo("FLOOR_AREA");
        assertThat(area.section()).isEqualTo("ROOMS");

        sweep.onStartup(); // restart between pause and answer
        answerOk(projectId, area, other(area));

        // the second pause: ROOMS done, ESTIMATE asks about the total
        long deadline = System.currentTimeMillis() + 240_000;
        while (System.currentTimeMillis() < deadline
                && !("AWAITING_DECISION".equals(jobStatus(jobId))
                && "AWAITING_DECISION".equals(sectionStatuses(jobId).get("ESTIMATE")))) {
            Thread.sleep(20);
        }
        Map<String, String> second = sectionStatuses(jobId);
        assertThat(second.get("ESTIMATE")).as(second.toString()).isEqualTo("AWAITING_DECISION");
        assertThat(second.get("ROOMS")).startsWith("COMPLETED");
        Pending total = pending(projectId);
        assertThat(total.code()).isEqualTo("ESTIMATE_TOTAL");
        answerOk(projectId, total, total.recommended());

        Finished f = awaitFinished(jobId);
        assertThat(f.status()).isIn("COMPLETED", "COMPLETED_WITH_WARNINGS");
        assertThat(jdbc.queryForList("SELECT decision_code || '|' || status FROM gdrive_import_decisions "
                + "WHERE job_id = ? ORDER BY id", String.class, jobId))
                .containsExactly("FLOOR_AREA|RESOLVED", "ESTIMATE_TOTAL|RESOLVED");
        // R25.10, 25.11: the chosen area is a reference only, the rooms keep their parsed floor areas
        assertThat(roomFigures(projectId)).containsExactly("laz1|6.04", "salon|20.69", "sypialnia|12.65");
        String roomsPart = sectionPart(jobId, "ROOMS");
        assertThat(roomsPart).contains("floorAreaDecided").contains("decidedByUser");
    }

    // ---------------------------------------------------------------- replace deletes nothing before the answer

    @Test
    @DisplayName("IMPORT_AND_REPLACE of ROOMS and of ESTIMATE pauses before the delete step; the answer replaces with the same data")
    void replaceDeletesNothingBeforeTheAnswer() throws Exception {
        requireAreaConflictFile();
        long projectId = baselineProject(AREA_FILE);

        // ROOMS: first import, then replace
        long importRooms = sectionAction(projectId, "IMPORT_ONLY", "ROOMS");
        awaitJobStatus(importRooms, "AWAITING_DECISION");
        Pending p1 = pending(projectId);
        answerOk(projectId, p1, p1.recommended());
        assertThat(awaitFinished(importRooms).status()).isIn("COMPLETED", "COMPLETED_WITH_WARNINGS");
        List<RoomRow> roomsBefore = rooms(projectId);
        List<String> roomFiguresBefore = roomFigures(projectId);
        assertThat(roomsBefore).hasSize(3);

        long replaceRooms = sectionAction(projectId, "IMPORT_AND_REPLACE", "ROOMS");
        awaitJobStatus(replaceRooms, "AWAITING_DECISION");
        assertThat(rooms(projectId)).as("R24.10: nothing deleted while paused").isEqualTo(roomsBefore);
        Pending p2 = pending(projectId);
        answerOk(projectId, p2, other(p2));
        assertThat(awaitFinished(replaceRooms).status()).isIn("COMPLETED", "COMPLETED_WITH_WARNINGS");
        assertThat(roomFigures(projectId)).isEqualTo(roomFiguresBefore);
        assertThat(rooms(projectId).stream().map(RoomRow::id).toList())
                .as("the replace re-created the rooms").doesNotContainAnyElementsOf(
                        roomsBefore.stream().map(RoomRow::id).toList());

        // ESTIMATE: first import, then replace
        long importEstimate = sectionAction(projectId, "IMPORT_ONLY", "ESTIMATE");
        awaitJobStatus(importEstimate, "AWAITING_DECISION");
        Pending p3 = pending(projectId);
        assertThat(p3.code()).isEqualTo("ESTIMATE_TOTAL");
        answerOk(projectId, p3, p3.recommended());
        assertThat(awaitFinished(importEstimate).status()).isIn("COMPLETED", "COMPLETED_WITH_WARNINGS");
        List<Long> linesBefore = lineIds(projectId);
        List<String> figuresBefore = lineFigures(projectId);
        assertThat(linesBefore).isNotEmpty();

        long replaceEstimate = sectionAction(projectId, "IMPORT_AND_REPLACE", "ESTIMATE");
        awaitJobStatus(replaceEstimate, "AWAITING_DECISION");
        assertThat(lineIds(projectId)).as("R24.10: nothing deleted while paused").isEqualTo(linesBefore);
        Pending p4 = pending(projectId);
        answerOk(projectId, p4, other(p4));
        assertThat(awaitFinished(replaceEstimate).status()).isIn("COMPLETED", "COMPLETED_WITH_WARNINGS");
        assertThat(lineFigures(projectId)).as("R25.11: another choice, same lines and prices")
                .isEqualTo(figuresBefore);
        assertThat(lineIds(projectId)).doesNotContainAnyElementsOf(linesBefore);
    }
}
