package com.foremen.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.method.HandlerMethod;

import com.foremen.config.i18n.MessageResolver;
import com.foremen.config.security.PermissionResolver;
import com.foremen.config.security.PermissionResolver.Completeness;
import com.foremen.config.security.RequiresPermission;
import com.foremen.controller.advice.ForemenControllerAdvice;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.GdriveImportSectionEntity;
import com.foremen.dao.model.GdriveImportSectionStage;
import com.foremen.dao.model.GdriveImportSectionStatus;
import com.foremen.dao.model.GdriveImportStatus;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.ProjectAccessCache;
import com.foremen.service.gdriveimport.GdriveImportErrors;
import com.foremen.service.gdriveimport.GdriveImportService;
import com.foremen.service.gdriveimport.GdriveImportService.JobSnapshot;
import com.foremen.service.gdriveimport.GdriveImportService.StartResult;

/**
 * FOR-05-04b task 4.13 (Requirements 3.1, 3.4, 3.5, 14.2, 18.1, 21.4, 22.8) - permissions, coded errors and
 * DTO shapes of {@link GdriveImportController}. Standalone MockMvc, mocked service and access cache.
 */
@DisplayName("GdriveImportController")
class GdriveImportControllerTest {

    private GdriveImportService service;
    private ProjectAccessCache accessCache;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(GdriveImportService.class);
        accessCache = mock(ProjectAccessCache.class);
        mvc = MockMvcBuilders.standaloneSetup(new GdriveImportController(service, accessCache))
                .setControllerAdvice(new ForemenControllerAdvice(new MessageResolver(new StaticMessageSource())))
                .build();
        login("7", "ROLE_MANAGER");
        when(accessCache.get(7L)).thenReturn(Set.of(10L));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static void login(String user, String role) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, List.of(new SimpleGrantedAuthority(role))));
    }

    private static GdriveImportJobEntity job(GdriveImportStatus status) {
        GdriveImportJobEntity j = new GdriveImportJobEntity();
        j.setId(5L);
        j.setProjectId(10L);
        j.setFileName("Estimate.xlsx");
        j.setStatus(status);
        return j;
    }

    private static GdriveImportSectionEntity section(String code, GdriveImportSectionStatus st, Integer total,
                                                     int done) {
        GdriveImportSectionEntity s = new GdriveImportSectionEntity();
        s.setCode(code);
        s.setStatus(st);
        s.setStage(st == GdriveImportSectionStatus.WAITING ? GdriveImportSectionStage.WAITING
                : GdriveImportSectionStage.WRITING);
        s.setTotal(total);
        s.setDone(done);
        return s;
    }

    @Test
    @DisplayName("permissions: start CREATE, reads READ, cancel UPDATE; all handlers are COMPLETE")
    void permissions() throws Exception {
        assertPermission("start", "CREATE", GdriveImportController.StartRequest.class);
        assertPermission("current", "READ", Long.class);
        assertPermission("report", "READ", Long.class);
        assertPermission("cancel", "UPDATE", Long.class);
    }

    private static void assertPermission(String name, String operation, Class<?> arg) throws Exception {
        Method m = GdriveImportController.class.getMethod(name, arg);
        RequiresPermission rp = m.getAnnotation(RequiresPermission.class);
        assertThat(rp).isNotNull();
        assertThat(rp.resource()).isEqualTo("PROJECTS");
        assertThat(rp.operation()).isEqualTo(operation);
        HandlerMethod hm = new HandlerMethod(new GdriveImportController(null, null), m);
        assertThat(new PermissionResolver().classifyCompleteness(hm)).isEqualTo(Completeness.COMPLETE);
    }

    @Test
    @DisplayName("start passes the caller id and answers { projectId, jobId }")
    void start() throws Exception {
        when(service.start(7L, "file-1", "Name", "Addr", "DRAFT")).thenReturn(new StartResult(10L, 5L));

        mvc.perform(post("/api/projects/import/gdrive").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fileId\":\"file-1\",\"projectName\":\"Name\",\"address\":\"Addr\",\"projectStatus\":\"DRAFT\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.projectId").value(10))
                .andExpect(jsonPath("$.jobId").value(5));
    }

    @Test
    @DisplayName("start: a forbidden Drive file answers 403 error.gdrive.forbidden")
    void startForbiddenFile() {
        when(service.start(any(), eq("f"), any(), any(), any()))
                .thenThrow(new ForemenApiException(HttpStatus.FORBIDDEN, "error.gdrive.forbidden"));

        assertThat(org.junit.jupiter.api.Assertions.assertThrows(ForemenApiException.class,
                () -> new GdriveImportController(service, accessCache)
                        .start(new GdriveImportController.StartRequest("f", null, null))).getMessageCode())
                .isEqualTo("error.gdrive.forbidden");
    }

    @Test
    @DisplayName("start: a running import answers 409 through the advice")
    void startConflict() throws Exception {
        when(service.start(any(), any(), any(), any(), any()))
                .thenThrow(new ForemenApiException(HttpStatus.CONFLICT, GdriveImportErrors.ALREADY_RUNNING));

        mvc.perform(post("/api/projects/import/gdrive").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fileId\":\"f\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("current: section DTO carries total, done, remaining; unknown total gives null remaining")
    void currentSections() throws Exception {
        GdriveImportSectionEntity est = section("ESTIMATE", GdriveImportSectionStatus.RUNNING, 20, 8);
        est.setSecondaryCode("filesCopied");
        est.setSecondaryDone(2);
        est.setSecondaryTotal(4);
        GdriveImportSectionEntity project = section("PROJECT", GdriveImportSectionStatus.COMPLETED, 1, 1);
        GdriveImportSectionEntity rooms = section("ROOMS", GdriveImportSectionStatus.RUNNING, null, 0);
        when(service.current(10L)).thenReturn(Optional.of(
                new JobSnapshot(job(GdriveImportStatus.RUNNING), List.of(project, rooms, est))));

        mvc.perform(get("/api/projects/10/import/gdrive/current"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(5))
                .andExpect(jsonPath("$.projectId").value(10))
                .andExpect(jsonPath("$.status").value("RUNNING"))
                .andExpect(jsonPath("$.fileName").value("Estimate.xlsx"))
                .andExpect(jsonPath("$.overall.sectionsDone").value(1))
                .andExpect(jsonPath("$.overall.sectionsTotal").value(3))
                .andExpect(jsonPath("$.sections[0].code").value("PROJECT"))
                .andExpect(jsonPath("$.sections[0].remaining").value(0))
                .andExpect(jsonPath("$.sections[1].total").isEmpty())
                .andExpect(jsonPath("$.sections[1].remaining").isEmpty())
                .andExpect(jsonPath("$.sections[1].dependsOn[0]").value("PROJECT"))
                .andExpect(jsonPath("$.sections[2].total").value(20))
                .andExpect(jsonPath("$.sections[2].done").value(8))
                .andExpect(jsonPath("$.sections[2].remaining").value(12))
                .andExpect(jsonPath("$.sections[2].tabs[0]").value("Oferta"))
                .andExpect(jsonPath("$.sections[2].secondary.code").value("filesCopied"))
                .andExpect(jsonPath("$.sections[2].secondary.done").value(2))
                .andExpect(jsonPath("$.sections[2].secondary.total").value(4));
    }

    @Test
    @DisplayName("current and report: 404 error.gdriveImport.notFound when the project has no job")
    void noJob() throws Exception {
        when(service.current(10L)).thenReturn(Optional.empty());

        mvc.perform(get("/api/projects/10/import/gdrive/current")).andExpect(status().isNotFound());
        mvc.perform(get("/api/projects/10/import/gdrive/report")).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("reads and cancel: a project outside the caller's access answers 404 and never reaches the service")
    void inaccessibleProject() throws Exception {
        mvc.perform(get("/api/projects/99/import/gdrive/current")).andExpect(status().isNotFound());
        mvc.perform(get("/api/projects/99/import/gdrive/report")).andExpect(status().isNotFound());
        mvc.perform(post("/api/projects/99/import/gdrive/cancel")).andExpect(status().isNotFound());

        verify(service, never()).current(any());
        verify(service, never()).cancel(any());
    }

    @Test
    @DisplayName("ADMIN bypasses the project access gate")
    void adminBypass() throws Exception {
        login("1", "ROLE_ADMIN");
        when(service.current(99L)).thenReturn(Optional.of(
                new JobSnapshot(job(GdriveImportStatus.COMPLETED), List.of())));

        mvc.perform(get("/api/projects/99/import/gdrive/current")).andExpect(status().isOk());
    }

    @Test
    @DisplayName("cancel: 204, 404 without a job and 409 on a terminal job")
    void cancel() throws Exception {
        mvc.perform(post("/api/projects/10/import/gdrive/cancel")).andExpect(status().isNoContent());
        verify(service).cancel(10L);

        doThrow(new ForemenApiException(HttpStatus.NOT_FOUND, GdriveImportErrors.NOT_FOUND))
                .when(service).cancel(10L);
        mvc.perform(post("/api/projects/10/import/gdrive/cancel")).andExpect(status().isNotFound());

        doThrow(new ForemenApiException(HttpStatus.CONFLICT, GdriveImportErrors.NOT_ACTIVE))
                .when(service).cancel(10L);
        mvc.perform(post("/api/projects/10/import/gdrive/cancel")).andExpect(status().isConflict());
    }

    @Test
    @DisplayName("report: sections with validators, checkpoints and lists, plus the stored review")
    void report() throws Exception {
        GdriveImportSectionEntity est = section("ESTIMATE", GdriveImportSectionStatus.COMPLETED_WITH_WARNINGS,
                3, 3);
        est.setPart(Map.of(
                "validators", List.of(Map.of("code", "ofertaVsSumaTotal", "result", "WARN")),
                "checkpoints", List.of(Map.of("code", "linesCreated", "section", "ESTIMATE",
                        "result", "PASSED", "passed", 3, "total", 3)),
                "lists", Map.of("unmatchedWorks", List.of(Map.of("sheet", "Oferta", "row", 14)))));
        GdriveImportJobEntity j = job(GdriveImportStatus.COMPLETED_WITH_WARNINGS);
        j.setReport(Map.of("review", Map.of(
                "verdict", "SUCCESS_WITH_WARNINGS",
                "score", Map.of("itemsTotal", 3, "itemsSucceeded", 2, "itemsWarned", 1, "itemsSkipped", 0,
                        "itemsFailed", 0, "checkpointsTotal", 1, "checkpointsPassed", 1,
                        "checkpointsWarned", 0, "checkpointsFailed", 0),
                "checkpoints", List.of(),
                "problems", List.of(Map.of("no", 1, "severity", "WARNING", "section", "ESTIMATE",
                        "code", "unmatchedWorks", "actionCode", "reviewUnmatchedWork")),
                "moneyChecks", List.of())));
        when(service.current(10L)).thenReturn(Optional.of(new JobSnapshot(j, List.of(est))));

        mvc.perform(get("/api/projects/10/import/gdrive/report"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobId").value(5))
                .andExpect(jsonPath("$.projectId").value(10))
                .andExpect(jsonPath("$.fileName").value("Estimate.xlsx"))
                .andExpect(jsonPath("$.sections[0].code").value("ESTIMATE"))
                .andExpect(jsonPath("$.sections[0].remaining").value(0))
                .andExpect(jsonPath("$.sections[0].validators[0].code").value("ofertaVsSumaTotal"))
                .andExpect(jsonPath("$.sections[0].checkpoints[0].section").value("ESTIMATE"))
                .andExpect(jsonPath("$.sections[0].lists.unmatchedWorks[0].row").value(14))
                .andExpect(jsonPath("$.review.verdict").value("SUCCESS_WITH_WARNINGS"))
                .andExpect(jsonPath("$.review.score.itemsWarned").value(1))
                .andExpect(jsonPath("$.review.problems[0].no").value(1))
                .andExpect(jsonPath("$.review.problems[0].actionCode").value("reviewUnmatchedWork"));
    }

    @Test
    @DisplayName("report: review is null while the job runs, section lists are empty without a part")
    void reportWithoutReview() throws Exception {
        when(service.current(10L)).thenReturn(Optional.of(new JobSnapshot(job(GdriveImportStatus.RUNNING),
                List.of(section("PROJECT", GdriveImportSectionStatus.RUNNING, null, 0)))));

        mvc.perform(get("/api/projects/10/import/gdrive/report"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.review").isEmpty())
                .andExpect(jsonPath("$.sections[0].validators.length()").value(0))
                .andExpect(jsonPath("$.sections[0].checkpoints.length()").value(0))
                .andExpect(jsonPath("$.sections[0].lists").isMap());
    }
}
