package com.foremen.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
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
import com.foremen.service.gdriveimport.action.ImportedDataProbe;
import com.jayway.jsonpath.JsonPath;

/**
 * FOR-05-04c task 12.7 - the section actions of {@code POST /api/projects/{id}/import/gdrive/sections} on
 * the {@code ROOMS} section, end to end on the real schema over the stub Drive and stub AI pipeline:
 * {@code IMPORT_ONLY}, {@code IMPORT_AND_ADD}, {@code IMPORT_AND_REPLACE}, {@code DELETE_IMPORTED}, and the
 * refusal of a {@code ROOMS} delete while {@code ESTIMATE} still holds imported data.
 *
 * <p>The fixture is {@code lok254.xlsx} (three rooms: salon, sypialnia, laz1). The money tolerance is
 * widened only so that the full import of the refusal case runs {@code ESTIMATE} to the end.
 *
 * <p>Repeatability: generator strategy - every test creates its own project (and, for the four modes, its
 * own completed {@code PROJECT} baseline job) under the per-instance run id; nothing is shared.
 *
 * <p>Validates: Requirements 10.3, 10.5, 10.6, 14.2, 16.1, 16.2, 16.3
 */
@TestPropertySource(properties = {
        "foremen.gdrive-import.tolerance-money=100000000",
        "foremen.gdrive-import.tolerance-money-minor=100000000"
})
class GdriveSectionActionIT extends GdriveImportPipelineItBase {

    private static final String FILE_ID = "stub-lok254";
    private static final String FIXTURE = "lok254.xlsx";

    @Autowired private GdriveImportJobDao jobDao;
    @Autowired private GdriveImportSectionDao sectionDao;
    @Autowired private ImportedDataProbe probe;

    // ---------------------------------------------------------------- helpers

    /** A project with a stored source file and a completed {@code PROJECT} section, so ROOMS may be imported. */
    private long baselineProject() {
        requireFixture(FIXTURE);
        long projectId = createProject("gdrive-12.7");
        tx().executeWithoutResult(s -> {
            projectDao.updateSourceFile(projectId, FILE_ID, FIXTURE);
            GdriveImportJobEntity job = new GdriveImportJobEntity();
            job.setProjectId(projectId);
            job.setCreatedById(user("ADMIN").getId());
            job.setFileId(FILE_ID);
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

    private MvcResult action(long projectId, String mode, String sections) throws Exception {
        return mockMvc.perform(post("/api/projects/" + projectId + "/import/gdrive/sections")
                .header("Authorization", bearer("ADMIN")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\":\"" + mode + "\",\"sections\":[" + sections + "]}")).andReturn();
    }

    /** Starts the action, asserts {@code 200}, waits for the job and returns it. */
    private Finished run(long projectId, String mode) throws Exception {
        MvcResult r = action(projectId, mode, "\"ROOMS\"");
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(200);
        long jobId = ((Number) JsonPath.read(r.getResponse().getContentAsString(), "$.jobId")).longValue();
        return awaitFinished(jobId);
    }

    private record RoomRow(long id, String label, Long jobId, String sectionCode) {
    }

    private List<RoomRow> rooms(long projectId) {
        return jdbc.query("SELECT id, label, import_job_id, import_section_code FROM rooms WHERE project_id = ? "
                + "ORDER BY id", (rs, i) -> new RoomRow(rs.getLong("id"), rs.getString("label"),
                (Long) rs.getObject("import_job_id"), rs.getString("import_section_code")), projectId);
    }

    private RoomRow room(long projectId, String label) {
        return rooms(projectId).stream().filter(r -> label.equals(r.label())).findFirst().orElseThrow();
    }

    /** Marks a room as edited after its import job finished (Requirement 13.1). */
    private void touch(long roomId) {
        jdbc.update("UPDATE rooms SET updated_date = (SELECT j.finished_at FROM gdrive_import_jobs j "
                + "WHERE j.id = rooms.import_job_id) + interval '1 hour' WHERE id = ?", roomId);
    }

    private String jobMode(long jobId) {
        return jdbc.queryForObject("SELECT mode FROM gdrive_import_jobs WHERE id = ?", String.class, jobId);
    }

    private long importOnly(long projectId) throws Exception {
        Finished f = run(projectId, "IMPORT_ONLY");
        assertThat(f.status()).isIn("COMPLETED", "COMPLETED_WITH_WARNINGS");
        return f.jobId();
    }

    // ---------------------------------------------------------------- the four modes

    @Test
    @DisplayName("IMPORT_ONLY imports ROOMS onto an empty section, tags the rooms, and is refused the second time")
    void importOnly() throws Exception {
        long projectId = baselineProject();
        long jobId = importOnly(projectId);

        assertThat(jobMode(jobId)).isEqualTo("IMPORT_ONLY");
        assertThat(rooms(projectId)).extracting(RoomRow::label).containsExactlyInAnyOrder("salon", "sypialnia", "laz1");
        assertThat(rooms(projectId)).allSatisfy(r -> {
            assertThat(r.jobId()).isEqualTo(jobId);
            assertThat(r.sectionCode()).isEqualTo("ROOMS");
        });
        Section s = awaitFinished(jobId).sections().get(GdriveImportSectionCode.ROOMS);
        assertThat(s.total()).isEqualTo(3);
        assertThat(s.succeeded() + s.warned()).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT source_file_id FROM projects WHERE id = ?", String.class, projectId))
                .isEqualTo(FILE_ID);
        // only the targeted section ran
        assertThat(awaitFinished(jobId).sections().keySet()).containsExactly(GdriveImportSectionCode.ROOMS);

        MvcResult again = action(projectId, "IMPORT_ONLY", "\"ROOMS\"");
        assertThat(again.getResponse().getStatus()).isEqualTo(409);
        assertThat(again.getResponse().getContentAsString()).contains("alreadyImported");
        assertThat(rooms(projectId)).hasSize(3);
    }

    @Test
    @DisplayName("IMPORT_AND_ADD creates only the missing room and leaves the present ones untouched")
    void importAndAdd() throws Exception {
        long projectId = baselineProject();
        importOnly(projectId);
        RoomRow salon = room(projectId, "salon");
        RoomRow laz = room(projectId, "laz1");
        jdbc.update("DELETE FROM rooms WHERE id = ?", room(projectId, "sypialnia").id());

        Finished f = run(projectId, "IMPORT_AND_ADD");

        assertThat(f.status()).isIn("COMPLETED", "COMPLETED_WITH_WARNINGS");
        assertThat(jobMode(f.jobId())).isEqualTo("IMPORT_AND_ADD");
        List<RoomRow> after = rooms(projectId);
        assertThat(after).extracting(RoomRow::label).containsExactlyInAnyOrder("salon", "sypialnia", "laz1");
        assertThat(room(projectId, "salon").id()).isEqualTo(salon.id());
        assertThat(room(projectId, "laz1").id()).isEqualTo(laz.id());
        assertThat(room(projectId, "sypialnia").jobId()).isEqualTo(f.jobId());
        Section s = f.sections().get(GdriveImportSectionCode.ROOMS);
        assertThat(s.total()).isEqualTo(3);
        assertThat(s.skipped()).isEqualTo(2);
        assertThat(s.done()).isEqualTo(3);
    }

    @Test
    @DisplayName("IMPORT_AND_REPLACE deletes the unedited rooms, keeps the edited one and re-imports the rest")
    void importAndReplace() throws Exception {
        long projectId = baselineProject();
        importOnly(projectId);
        RoomRow salon = room(projectId, "salon");
        RoomRow sypialnia = room(projectId, "sypialnia");
        touch(salon.id());

        Finished f = run(projectId, "IMPORT_AND_REPLACE");

        assertThat(f.status()).isIn("COMPLETED", "COMPLETED_WITH_WARNINGS");
        assertThat(jobMode(f.jobId())).isEqualTo("IMPORT_AND_REPLACE");
        assertThat(rooms(projectId)).extracting(RoomRow::label).containsExactlyInAnyOrder("salon", "sypialnia", "laz1");
        assertThat(room(projectId, "salon").id()).as("edited room is kept").isEqualTo(salon.id());
        assertThat(room(projectId, "salon").jobId()).isNotEqualTo(f.jobId());
        assertThat(room(projectId, "sypialnia").id()).as("unedited room is replaced").isNotEqualTo(sypialnia.id());
        assertThat(room(projectId, "sypialnia").jobId()).isEqualTo(f.jobId());
        Section s = f.sections().get(GdriveImportSectionCode.ROOMS);
        assertThat(s.total()).as("2 deletes + 3 parsed rooms").isEqualTo(5);
        assertThat(s.done()).isEqualTo(5);
        assertThat(s.skipped()).as("the kept salon is not created twice").isEqualTo(1);
    }

    @Test
    @DisplayName("DELETE_IMPORTED removes the unedited rooms without calling Drive and keeps the edited one")
    void deleteImported() throws Exception {
        long projectId = baselineProject();
        importOnly(projectId);
        RoomRow salon = room(projectId, "salon");
        touch(salon.id());

        FAILING_DOWNLOADS.add(FILE_ID); // a DELETE_IMPORTED job must not fetch the workbook (Requirement 11.4)
        Finished f;
        try {
            f = run(projectId, "DELETE_IMPORTED");
        } finally {
            FAILING_DOWNLOADS.remove(FILE_ID);
        }

        assertThat(f.status()).isIn("COMPLETED", "COMPLETED_WITH_WARNINGS");
        assertThat(jobMode(f.jobId())).isEqualTo("DELETE_IMPORTED");
        assertThat(rooms(projectId)).extracting(RoomRow::id).containsExactly(salon.id());
        Section s = f.sections().get(GdriveImportSectionCode.ROOMS);
        assertThat(s.total()).isEqualTo(2);
        assertThat(s.succeeded()).isEqualTo(2);
        // a manual room that never had a tag is never a candidate (Requirement 12.3)
        long manual = seedRoom(projectId, "manual-" + runId, "10.00");
        Finished again = run(projectId, "DELETE_IMPORTED");
        assertThat(again.sections().get(GdriveImportSectionCode.ROOMS).total()).isZero();
        assertThat(rooms(projectId)).extracting(RoomRow::id).containsExactlyInAnyOrder(salon.id(), manual);
    }

    // ---------------------------------------------------------------- dependency refusal

    @Test
    @DisplayName("DELETE_IMPORTED and IMPORT_AND_REPLACE on ROOMS are refused while ESTIMATE holds imported data")
    void deleteRoomsRefusedWhileEstimateHoldsImportedData() throws Exception {
        requireFixture(FIXTURE);
        Finished full = awaitFinished(startJob(FILE_ID));
        long projectId = full.projectId();
        assumeTrue(full.sections().get(GdriveImportSectionCode.ESTIMATE).status().startsWith("COMPLETED"),
                "ESTIMATE did not complete on the fixture: " + full.sections());
        assertThat(probe.hasUneditedImportedRows(projectId, GdriveImportSectionCode.ESTIMATE)).isTrue();
        List<RoomRow> roomsBefore = rooms(projectId);
        long jobsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM gdrive_import_jobs WHERE project_id = ?",
                Long.class, projectId);
        assertThat(roomsBefore).isNotEmpty();

        for (String mode : List.of("DELETE_IMPORTED", "IMPORT_AND_REPLACE")) {
            MvcResult r = action(projectId, mode, "\"ROOMS\"");
            String body = r.getResponse().getContentAsString();
            assertThat(r.getResponse().getStatus()).as(body).isEqualTo(409);
            assertThat(body).contains("blockedByDependents").contains("ESTIMATE");
        }
        assertThat(rooms(projectId)).isEqualTo(roomsBefore);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM gdrive_import_jobs WHERE project_id = ?", Long.class,
                projectId)).isEqualTo(jobsBefore);
    }
}
