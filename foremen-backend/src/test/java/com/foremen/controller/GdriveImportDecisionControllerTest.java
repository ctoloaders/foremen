package com.foremen.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.lang.reflect.Method;
import java.time.Instant;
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
import com.foremen.dao.model.DecisionEntity;
import com.foremen.dao.model.DecisionStatus;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.GdriveImportStatus;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.ProjectAccessCache;
import com.foremen.service.gdriveimport.GdriveImportErrors;
import com.foremen.service.gdriveimport.GdriveImportService;
import com.foremen.service.gdriveimport.GdriveImportService.JobSnapshot;
import com.foremen.service.gdriveimport.decision.GdriveImportDecisionService;

/**
 * FOR-05-04c task 21.6 (Requirements 25.1, 25.2, 31.3) - guard, coded errors and DTO fields of the decision
 * endpoint and of {@code current}.
 */
@DisplayName("GdriveImportDecisionController")
class GdriveImportDecisionControllerTest {

    private GdriveImportDecisionService service;
    private ProjectAccessCache accessCache;
    private GdriveImportService importService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(GdriveImportDecisionService.class);
        accessCache = mock(ProjectAccessCache.class);
        importService = mock(GdriveImportService.class);
        mvc = MockMvcBuilders.standaloneSetup(new GdriveImportDecisionController(service, accessCache),
                        new GdriveImportController(importService, accessCache))
                .setControllerAdvice(new ForemenControllerAdvice(new MessageResolver(new StaticMessageSource())))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("7", null,
                List.of(new SimpleGrantedAuthority("ROLE_MANAGER"))));
        when(accessCache.get(7L)).thenReturn(Set.of(10L));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static DecisionEntity decision(DecisionStatus st) {
        DecisionEntity d = new DecisionEntity();
        d.setId(3L);
        d.setJobId(5L);
        d.setSectionCode("ESTIMATE");
        d.setDecisionCode("ESTIMATE_TOTAL");
        d.setUnit("MONEY");
        d.setStatus(st);
        d.setCandidates(List.of(Map.of("code", "SUMA", "value", 100)));
        d.setRecommendedCode("SUMA");
        d.setCreatedAt(Instant.parse("2026-01-01T10:00:00Z"));
        if (st == DecisionStatus.RESOLVED) {
            d.setChosenCode("SUMA");
            d.setChosenValue(new BigDecimal("100"));
            d.setResolvedById(7L);
            d.setResolvedAt(Instant.parse("2026-01-01T10:05:00Z"));
            d.setResolutionMethod("USER");
        }
        return d;
    }

    @Test
    @DisplayName("guard: PROJECTS UPDATE, COMPLETE")
    void permission() throws Exception {
        Method m = GdriveImportDecisionController.class.getMethod("resolve", Long.class, Long.class,
                GdriveImportDecisionController.ResolveDecisionRequest.class);
        RequiresPermission rp = m.getAnnotation(RequiresPermission.class);
        assertThat(rp.resource()).isEqualTo("PROJECTS");
        assertThat(rp.operation()).isEqualTo("UPDATE");
        assertThat(new PermissionResolver().classifyCompleteness(
                new HandlerMethod(new GdriveImportDecisionController(null, null), m)))
                .isEqualTo(Completeness.COMPLETE);
    }

    @Test
    @DisplayName("resolve passes the project, decision, choice and caller; answers the resolved decision")
    void resolve() throws Exception {
        when(service.resolve(10L, 3L, "SUMA", 7L)).thenReturn(decision(DecisionStatus.RESOLVED));

        mvc.perform(post("/api/projects/10/import/gdrive/decisions/3").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"choice\":\"SUMA\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(3))
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andExpect(jsonPath("$.chosenCode").value("SUMA"))
                .andExpect(jsonPath("$.resolvedBy").value(7));
    }

    @Test
    @DisplayName("service errors keep their status: 400 choice invalid, 409 not pending, 404 not found")
    void errors() throws Exception {
        when(service.resolve(10L, 3L, "X", 7L)).thenThrow(
                new ForemenApiException(HttpStatus.BAD_REQUEST, GdriveImportErrors.DECISION_CHOICE_INVALID));
        when(service.resolve(10L, 4L, "SUMA", 7L)).thenThrow(
                new ForemenApiException(HttpStatus.CONFLICT, GdriveImportErrors.DECISION_NOT_PENDING));
        when(service.resolve(10L, 5L, "SUMA", 7L)).thenThrow(
                new ForemenApiException(HttpStatus.NOT_FOUND, GdriveImportErrors.DECISION_NOT_FOUND));

        mvc.perform(post("/api/projects/10/import/gdrive/decisions/3").contentType(MediaType.APPLICATION_JSON)
                .content("{\"choice\":\"X\"}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/projects/10/import/gdrive/decisions/4").contentType(MediaType.APPLICATION_JSON)
                .content("{\"choice\":\"SUMA\"}")).andExpect(status().isConflict());
        mvc.perform(post("/api/projects/10/import/gdrive/decisions/5").contentType(MediaType.APPLICATION_JSON)
                .content("{\"choice\":\"SUMA\"}")).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("a project the caller cannot access answers 404 and never reaches the service")
    void inaccessibleProject() throws Exception {
        mvc.perform(post("/api/projects/99/import/gdrive/decisions/3").contentType(MediaType.APPLICATION_JSON)
                .content("{\"choice\":\"SUMA\"}")).andExpect(status().isNotFound());
        verify(service, never()).resolve(99L, 3L, "SUMA", 7L);
    }

    @Test
    @DisplayName("current carries pendingDecisions[] and resolvedDecisions[]")
    void currentCarriesDecisions() throws Exception {
        GdriveImportJobEntity job = new GdriveImportJobEntity();
        job.setId(5L);
        job.setProjectId(10L);
        job.setStatus(GdriveImportStatus.AWAITING_DECISION);
        when(importService.current(10L)).thenReturn(Optional.of(new JobSnapshot(job, List.of(),
                List.of(decision(DecisionStatus.PENDING), decision(DecisionStatus.RESOLVED)))));

        mvc.perform(get("/api/projects/10/import/gdrive/current"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pendingDecisions.length()").value(1))
                .andExpect(jsonPath("$.pendingDecisions[0].code").value("ESTIMATE_TOTAL"))
                .andExpect(jsonPath("$.pendingDecisions[0].recommendedCode").value("SUMA"))
                .andExpect(jsonPath("$.pendingDecisions[0].chosenCode").doesNotExist())
                .andExpect(jsonPath("$.resolvedDecisions[0].chosenCode").value("SUMA"));
        mvc.perform(get("/api/projects/10/import/gdrive/report"))
                .andExpect(jsonPath("$.pendingDecisions.length()").value(1))
                .andExpect(jsonPath("$.resolvedDecisions.length()").value(1));
    }
}
