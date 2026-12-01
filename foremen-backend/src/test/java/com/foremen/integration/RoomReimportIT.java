package com.foremen.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;

import com.jayway.jsonpath.JsonPath;

/**
 * FOR-05-14 task 3.3 - re-import of an existing room against the real schema: single-room recognition for
 * the room, the pending draft with its before/after comparison, apply with a per-field choice, cancel, and
 * the access / validation edges.
 *
 * <p>Repeatability: generator strategy - every test creates its own project and room under a per-instance
 * run id; nothing is shared between tests.
 *
 * <p>Validates: Requirements 3.7, 3.8, 3.9, 3.10
 */
class RoomReimportIT extends RoomsAutoimportItBase {

    private String body(MvcResult r) throws Exception {
        return r.getResponse().getContentAsString();
    }

    /** Starts the re-import of the room with an uploaded plan and waits for the job; returns the job id. */
    private long reimportJob(long roomId) throws Exception {
        MockMultipartHttpServletRequestBuilder b = multipart("/api/rooms/" + roomId + "/reimport")
                .file(png("file", "plan.png"))
                .param("prompt", prompt("STUB:MM_UNITS"))
                .header("Authorization", bearer("ADMIN"));
        MvcResult r = mockMvc.perform(b).andReturn();
        assertThat(r.getResponse().getStatus()).as(body(r)).isEqualTo(202);
        long jobId = ((Number) JsonPath.read(body(r), "$.jobId")).longValue();
        awaitStatus(jobId, "COMPLETED");
        return jobId;
    }

    private MvcResult capture(long roomId, long jobId) throws Exception {
        return mockMvc.perform(put("/api/rooms/" + roomId + "/reimport/draft")
                .header("Authorization", bearer("ADMIN"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"jobId\":" + jobId + "}")).andReturn();
    }

    private MvcResult apply(long roomId, boolean force, String... fields) throws Exception {
        String json = JsonPath.parse(Map.of("fields", List.of(fields))).jsonString();
        return mockMvc.perform(post("/api/rooms/" + roomId + "/reimport/draft/apply?force=" + force)
                .header("Authorization", bearer("ADMIN"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json)).andReturn();
    }

    private int drafts(long roomId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM room_reimport_drafts WHERE room_id = ?",
                Integer.class, roomId);
    }

    @Test
    @DisplayName("re-import: draft keeps the room unchanged, apply takes only the chosen fields, draft is removed")
    void draftThenApplyChosenFields() throws Exception {
        long projectId = createProject("reimport-apply");
        long roomId = seedRoom(projectId, "Kitchen", "10.00");
        long jobId = reimportJob(roomId);

        MvcResult captured = capture(roomId, jobId);
        assertThat(captured.getResponse().getStatus()).as(body(captured)).isEqualTo(200);
        assertThat(drafts(roomId)).isEqualTo(1);
        // the room itself is untouched while the draft is pending
        assertThat(jdbc.queryForObject("SELECT floor_area FROM rooms WHERE id = ?", java.math.BigDecimal.class,
                roomId)).isEqualByComparingTo("10.00");

        MvcResult view = mockMvc.perform(get("/api/rooms/" + roomId + "/reimport/draft")
                .header("Authorization", bearer("ADMIN"))).andReturn();
        assertThat(view.getResponse().getStatus()).isEqualTo(200);
        assertThat(JsonPath.<List<Boolean>>read(body(view), "$.fields[?(@.field=='geometry')].changed"))
                .containsExactly(true);
        assertThat(JsonPath.<List<Object>>read(body(view), "$.fields[?(@.field=='ceilingHeight')].recognized"))
                .hasSize(1);

        // take geometry, ceiling height and floor area; the label stays (the manual floor area would otherwise be kept)
        MvcResult applied = apply(roomId, false, "geometry", "ceilingHeight", "floorArea");
        assertThat(applied.getResponse().getStatus()).as(body(applied)).isEqualTo(200);
        assertThat(JsonPath.<List<Integer>>read(body(applied), "$.updated")).hasSize(1);

        assertThat(jdbc.queryForObject("SELECT label FROM rooms WHERE id = ?", String.class, roomId))
                .isEqualTo("Kitchen");
        assertThat(jdbc.queryForObject("SELECT ceiling_height FROM rooms WHERE id = ?",
                java.math.BigDecimal.class, roomId)).isEqualByComparingTo("2.6");
        assertThat(jdbc.queryForObject("SELECT floor_area FROM rooms WHERE id = ?", java.math.BigDecimal.class,
                roomId)).isEqualByComparingTo("13.12");
        assertThat(drafts(roomId)).isZero();
    }

    @Test
    @DisplayName("cancel discards the draft and leaves the room unchanged; a later read is 404")
    void cancelDiscardsDraft() throws Exception {
        long projectId = createProject("reimport-cancel");
        long roomId = seedRoom(projectId, "Hall", "7.00");
        capture(roomId, reimportJob(roomId));
        assertThat(drafts(roomId)).isEqualTo(1);

        MvcResult del = mockMvc.perform(delete("/api/rooms/" + roomId + "/reimport/draft")
                .header("Authorization", bearer("ADMIN"))).andReturn();
        assertThat(del.getResponse().getStatus()).isEqualTo(204);
        assertThat(drafts(roomId)).isZero();
        assertThat(jdbc.queryForObject("SELECT floor_area FROM rooms WHERE id = ?", java.math.BigDecimal.class,
                roomId)).isEqualByComparingTo("7.00");
        MvcResult view = mockMvc.perform(get("/api/rooms/" + roomId + "/reimport/draft")
                .header("Authorization", bearer("ADMIN"))).andReturn();
        assertThat(view.getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    @DisplayName("apply without fields or with an unknown field is 400 and keeps the draft")
    void applyRejectsBadFieldChoice() throws Exception {
        long projectId = createProject("reimport-bad-fields");
        long roomId = seedRoom(projectId, "Bath", "4.00");
        capture(roomId, reimportJob(roomId));

        assertThat(apply(roomId, false).getResponse().getStatus()).isEqualTo(400);
        assertThat(apply(roomId, false, "nope").getResponse().getStatus()).isEqualTo(400);
        assertThat(drafts(roomId)).isEqualTo(1);
    }

    @Test
    @DisplayName("a job of another project cannot become the draft; a room without a source crop needs a file")
    void rejectsForeignJobAndMissingSource() throws Exception {
        long projectId = createProject("reimport-foreign-a");
        long otherProject = createProject("reimport-foreign-b");
        long roomId = seedRoom(projectId, "Room", "5.00");
        long otherRoom = seedRoom(otherProject, "Other", "5.00");
        long jobId = reimportJob(otherRoom);

        assertThat(capture(roomId, jobId).getResponse().getStatus()).isEqualTo(409);
        assertThat(drafts(roomId)).isZero();

        MvcResult noSource = mockMvc.perform(multipart("/api/rooms/" + roomId + "/reimport")
                .header("Authorization", bearer("ADMIN"))).andReturn();
        assertThat(noSource.getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    @DisplayName("a user outside the project reads the room as 404")
    void outsideProjectIs404() throws Exception {
        long projectId = createProject("reimport-scope");
        long roomId = seedRoom(projectId, "Scoped", "5.00");
        MvcResult view = mockMvc.perform(get("/api/rooms/" + roomId + "/reimport/draft")
                .header("Authorization", bearer("MANAGER"))).andReturn();
        assertThat(view.getResponse().getStatus()).isEqualTo(404);
    }
}
