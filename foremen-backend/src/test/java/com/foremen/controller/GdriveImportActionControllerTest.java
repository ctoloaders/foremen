package com.foremen.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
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
import com.foremen.dao.model.GdriveImportMode;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.ProjectAccessCache;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.action.GdriveImportActionPreviewService;
import com.foremen.service.gdriveimport.action.GdriveImportActionPreviewService.DeletionCount;
import com.foremen.service.gdriveimport.action.GdriveImportActionPreviewService.Preview;
import com.foremen.service.gdriveimport.action.GdriveImportActionPreviewService.SectionPreview;
import com.foremen.service.gdriveimport.action.GdriveImportActionService;
import com.foremen.service.gdriveimport.action.SectionActionRules;

/**
 * FOR-05-04c task 12.6 (Requirements 10.2, 18.2, 18.3) - permissions, project access, coded refusals and DTO
 * shapes of {@link GdriveImportActionController}. Standalone MockMvc, mocked services.
 */
@DisplayName("GdriveImportActionController")
class GdriveImportActionControllerTest {

    private GdriveImportActionService service;
    private GdriveImportActionPreviewService previewService;
    private ProjectAccessCache accessCache;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(GdriveImportActionService.class);
        previewService = mock(GdriveImportActionPreviewService.class);
        accessCache = mock(ProjectAccessCache.class);
        mvc = MockMvcBuilders.standaloneSetup(new GdriveImportActionController(service, previewService, accessCache))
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

    @Test
    @DisplayName("permissions: start UPDATE, preview READ, both PROJECTS and COMPLETE")
    void permissions() throws Exception {
        assertPermission("start", "UPDATE", Long.class, GdriveImportActionController.StartSectionActionRequest.class);
        assertPermission("preview", "READ", Long.class, GdriveImportMode.class, List.class);
    }

    private static void assertPermission(String name, String operation, Class<?>... args) throws Exception {
        Method m = GdriveImportActionController.class.getMethod(name, args);
        RequiresPermission rp = m.getAnnotation(RequiresPermission.class);
        assertThat(rp).isNotNull();
        assertThat(rp.resource()).isEqualTo("PROJECTS");
        assertThat(rp.operation()).isEqualTo(operation);
        HandlerMethod hm = new HandlerMethod(new GdriveImportActionController(null, null, null), m);
        assertThat(new PermissionResolver().classifyCompleteness(hm)).isEqualTo(Completeness.COMPLETE);
    }

    @Test
    @DisplayName("start passes caller, action, sections and fileId and answers { jobId }")
    void start() throws Exception {
        when(service.start(7L, 10L, GdriveImportMode.IMPORT_AND_REPLACE,
                List.of(GdriveImportSectionCode.ROOMS, GdriveImportSectionCode.TEAM), "f-1")).thenReturn(55L);

        mvc.perform(post("/api/projects/10/import/gdrive/sections").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"IMPORT_AND_REPLACE\",\"sections\":[\"ROOMS\",\"TEAM\"],"
                                + "\"fileId\":\"f-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobId").value(55));
    }

    @Test
    @DisplayName("start: a coded refusal answers 409 and params of the service")
    void startRefused() throws Exception {
        when(service.start(any(), eq(10L), any(), any(), any())).thenThrow(
                new ForemenApiException(HttpStatus.CONFLICT, SectionActionRules.BLOCKED_BY_DEPENDENTS)
                        .withParams(Map.of("section", "ROOMS", "sections", List.of("ESTIMATE"))));

        mvc.perform(post("/api/projects/10/import/gdrive/sections").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"DELETE_IMPORTED\",\"sections\":[\"ROOMS\"]}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.params.section").value("ROOMS"))
                .andExpect(jsonPath("$.params.sections[0]").value("ESTIMATE"));
    }

    @Test
    @DisplayName("an inaccessible project answers 404 and reaches no service")
    void inaccessibleProject() throws Exception {
        mvc.perform(post("/api/projects/99/import/gdrive/sections").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"IMPORT_ONLY\",\"sections\":[\"ROOMS\"]}"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/projects/99/import/gdrive/sections/preview")
                        .param("action", "DELETE_IMPORTED").param("sections", "ROOMS"))
                .andExpect(status().isNotFound());

        verify(service, never()).start(any(), any(), any(), any(), any());
        verify(previewService, never()).preview(any(), any(), any(), any());
    }

    @Test
    @DisplayName("an ADMIN reaches a project that is not in the access cache")
    void adminBypass() throws Exception {
        login("1", "ROLE_ADMIN");
        when(service.start(1L, 99L, GdriveImportMode.IMPORT_ONLY, List.of(GdriveImportSectionCode.ROOMS), null))
                .thenReturn(3L);

        mvc.perform(post("/api/projects/99/import/gdrive/sections").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"IMPORT_ONLY\",\"sections\":[\"ROOMS\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobId").value(3));
    }

    @Test
    @DisplayName("preview answers per-section verdicts, blocking sections and deletionCounts")
    void preview() throws Exception {
        Preview body = new Preview("DELETE_IMPORTED", false,
                List.of(new SectionPreview("ROOMS", false, SectionActionRules.BLOCKED_BY_DEPENDENTS,
                                List.of("ESTIMATE"), List.of(), "DELETE_IMPORTED"),
                        new SectionPreview("TEAM", true, null, List.of(), List.of(), "DELETE_IMPORTED")),
                List.of("ESTIMATE"), List.of(),
                Map.of("TEAM", new DeletionCount(4, 1)));
        when(previewService.preview(7L, 10L, GdriveImportMode.DELETE_IMPORTED,
                List.of(GdriveImportSectionCode.ROOMS, GdriveImportSectionCode.TEAM))).thenReturn(body);

        mvc.perform(get("/api/projects/10/import/gdrive/sections/preview")
                        .param("action", "DELETE_IMPORTED").param("sections", "ROOMS,TEAM"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.action").value("DELETE_IMPORTED"))
                .andExpect(jsonPath("$.activeJob").value(false))
                .andExpect(jsonPath("$.sections[0].code").value("ROOMS"))
                .andExpect(jsonPath("$.sections[0].allowed").value(false))
                .andExpect(jsonPath("$.sections[0].refusalCode").value(SectionActionRules.BLOCKED_BY_DEPENDENTS))
                .andExpect(jsonPath("$.sections[0].blockedBy[0]").value("ESTIMATE"))
                .andExpect(jsonPath("$.sections[1].allowed").value(true))
                .andExpect(jsonPath("$.blockedBy[0]").value("ESTIMATE"))
                .andExpect(jsonPath("$.deletionCounts.TEAM.toDelete").value(4))
                .andExpect(jsonPath("$.deletionCounts.TEAM.kept").value(1));
    }

    @Test
    @DisplayName("preview without sections or with an unknown action answers 400")
    void previewBadRequest() throws Exception {
        mvc.perform(get("/api/projects/10/import/gdrive/sections/preview").param("action", "DELETE_IMPORTED"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/projects/10/import/gdrive/sections/preview")
                        .param("action", "NOPE").param("sections", "ROOMS"))
                .andExpect(status().isBadRequest());
    }
}
