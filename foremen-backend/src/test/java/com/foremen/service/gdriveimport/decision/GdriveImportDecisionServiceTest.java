package com.foremen.service.gdriveimport.decision;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.dao.DecisionDao;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.GdriveImportSectionDao;
import com.foremen.dao.model.DecisionEntity;
import com.foremen.dao.model.DecisionStatus;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.gdriveimport.GdriveImportDispatcher;
import com.foremen.service.gdriveimport.GdriveImportErrors;
import com.foremen.service.gdriveimport.decision.DecisionCandidates.Candidate;
import com.foremen.service.gdriveimport.parse.DecisionRequest;

/** FOR-05-04c task 21.3 - {@link GdriveImportDecisionService} and {@link DecisionRequiredException}. */
class GdriveImportDecisionServiceTest {

    private static final long JOB = 7L;
    private static final long PROJECT = 3L;
    private static final long DECISION = 11L;

    private DecisionDao decisionDao;
    private GdriveImportJobDao jobDao;
    private GdriveImportSectionDao sectionDao;
    private GdriveImportDispatcher dispatcher;
    private GdriveImportDecisionService service;

    @BeforeEach
    void setUp() {
        decisionDao = mock(DecisionDao.class);
        jobDao = mock(GdriveImportJobDao.class);
        sectionDao = mock(GdriveImportSectionDao.class);
        dispatcher = mock(GdriveImportDispatcher.class);
        service = service(false);
    }

    @SuppressWarnings("unchecked")
    private GdriveImportDecisionService service(boolean auto) {
        ObjectProvider<GdriveImportDispatcher> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(dispatcher);
        GdriveImportProperties props = new GdriveImportProperties(false, null, 4, 20, null, null, null, null, null,
                true, 1000, "python3", "x", false, false, null, 2, null, null, true, 0.7, null, auto, null);
        return new GdriveImportDecisionService(decisionDao, jobDao, sectionDao, props, provider);
    }

    private static DecisionCandidates.Result candidates() {
        Candidate a = new Candidate("SUMA_NET_LESS_ANNEXES", List.of("SUMA_NET_LESS_ANNEXES"),
                new BigDecimal("1000.00"), "Suma", null);
        Candidate b = new Candidate("OFERTA_PRICED_SUM", List.of("OFERTA_PRICED_SUM", "OFERTA_LINES_SUM"),
                new BigDecimal("1200.50"), "Oferta", null);
        return new DecisionCandidates.Result(List.of(a, b), b);
    }

    private static DecisionEntity pending() {
        DecisionEntity d = new DecisionEntity();
        d.setId(DECISION);
        d.setJobId(JOB);
        d.setSectionCode("ESTIMATE");
        d.setDecisionCode(DecisionCandidates.ESTIMATE_TOTAL);
        d.setUnit("MONEY");
        d.setStatus(DecisionStatus.PENDING);
        d.setCandidates(candidates().candidates().stream().map(Candidate::toMap).toList());
        d.setRecommendedCode("OFERTA_PRICED_SUM");
        return d;
    }

    private void activeJob(long jobId) {
        GdriveImportJobEntity job = new GdriveImportJobEntity();
        job.setId(jobId);
        job.setCreatedById(5L);
        when(jobDao.findActiveByProjectId(PROJECT)).thenReturn(Optional.of(job));
        when(jobDao.findById(jobId)).thenReturn(Optional.of(job));
    }

    private static ForemenApiException api(Runnable r) {
        try {
            r.run();
        } catch (ForemenApiException e) {
            return e;
        }
        throw new AssertionError("expected ForemenApiException");
    }

    @Test
    @DisplayName("resolve: stores the choice, resets the section to WAITING, resumes the job, dispatches")
    void resolveHappyPath() {
        activeJob(JOB);
        when(decisionDao.findById(DECISION)).thenReturn(Optional.of(pending()));
        when(decisionDao.resolvePending(eq(DECISION), eq("OFERTA_LINES_SUM"), eq(new BigDecimal("1200.50")),
                eq(9L), eq("USER"), any())).thenReturn(1);

        service.resolve(PROJECT, DECISION, "OFERTA_LINES_SUM", 9L);

        verify(sectionDao).resetAwaitingDecision(JOB, "ESTIMATE");
        verify(jobDao).resumeFromDecision(JOB);
        verify(dispatcher).dispatch(JOB);
    }

    @Test
    @DisplayName("resolve: unknown id gives 404 decisionNotFound")
    void resolveUnknown() {
        when(decisionDao.findById(DECISION)).thenReturn(Optional.empty());
        ForemenApiException e = api(() -> service.resolve(PROJECT, DECISION, "X", 9L));
        assertThat(e.getStatus().value()).isEqualTo(404);
        assertThat(e.getMessageCode()).isEqualTo(GdriveImportErrors.DECISION_NOT_FOUND);
    }

    @Test
    @DisplayName("resolve: a choice that is no candidate code gives 400 decisionChoiceInvalid and changes nothing")
    void resolveInvalidChoice() {
        activeJob(JOB);
        when(decisionDao.findById(DECISION)).thenReturn(Optional.of(pending()));
        ForemenApiException e = api(() -> service.resolve(PROJECT, DECISION, "NOPE", 9L));
        assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(e.getMessageCode()).isEqualTo(GdriveImportErrors.DECISION_CHOICE_INVALID);
        verify(decisionDao, never()).resolvePending(anyLong(), any(), any(), any(), any(), any());
        verify(dispatcher, never()).dispatch(anyLong());
    }

    @Test
    @DisplayName("resolve: a decision of another job, or one that is not PENDING, gives 409 decisionNotPending")
    void resolveNotPending() {
        activeJob(99L);
        when(decisionDao.findById(DECISION)).thenReturn(Optional.of(pending()));
        assertThat(api(() -> service.resolve(PROJECT, DECISION, "OFERTA_PRICED_SUM", 9L)).getMessageCode())
                .isEqualTo(GdriveImportErrors.DECISION_NOT_PENDING);

        activeJob(JOB);
        DecisionEntity resolved = pending();
        resolved.setStatus(DecisionStatus.RESOLVED);
        when(decisionDao.findById(DECISION)).thenReturn(Optional.of(resolved));
        ForemenApiException e = api(() -> service.resolve(PROJECT, DECISION, "OFERTA_PRICED_SUM", 9L));
        assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    @DisplayName("resolve: a lost status-conditional update gives 409 and does not resume or dispatch")
    void resolveLostRace() {
        activeJob(JOB);
        when(decisionDao.findById(DECISION)).thenReturn(Optional.of(pending()));
        when(decisionDao.resolvePending(anyLong(), any(), any(), any(), any(), any())).thenReturn(0);
        ForemenApiException e = api(() -> service.resolve(PROJECT, DECISION, "SUMA_NET_LESS_ANNEXES", 9L));
        assertThat(e.getMessageCode()).isEqualTo(GdriveImportErrors.DECISION_NOT_PENDING);
        verify(sectionDao, never()).resetAwaitingDecision(anyLong(), any());
        verify(jobDao, never()).resumeFromDecision(anyLong());
        verify(dispatcher, never()).dispatch(anyLong());
    }

    @Test
    @DisplayName("raise: inserts a PENDING row with candidates, recommendation and details")
    void raiseInserts() {
        when(decisionDao.findFirstByJobIdAndDecisionCodeAndStatusOrderByIdDesc(JOB, "ESTIMATE_TOTAL",
                DecisionStatus.PENDING)).thenReturn(Optional.empty());
        when(decisionDao.saveAndFlush(any(DecisionEntity.class))).thenAnswer(i -> i.getArgument(0));

        DecisionEntity d = service.raise(JOB, new DecisionRequiredException("ESTIMATE",
                new DecisionRequest("ESTIMATE_TOTAL", "OFERTA", Map.of("k", 1)), candidates(), "MONEY"));

        assertThat(d.getStatus()).isEqualTo(DecisionStatus.PENDING);
        assertThat(d.getSectionCode()).isEqualTo("ESTIMATE");
        assertThat(d.getUnit()).isEqualTo("MONEY");
        assertThat(d.getRecommendedCode()).isEqualTo("OFERTA_PRICED_SUM");
        assertThat(d.getCandidates()).hasSize(2);
        assertThat(d.getDetails()).containsEntry("k", 1);
    }

    @Test
    @DisplayName("raise: a rerun reuses the pending decision of the same code instead of inserting")
    void raiseReusesPending() {
        DecisionEntity existing = pending();
        when(decisionDao.findFirstByJobIdAndDecisionCodeAndStatusOrderByIdDesc(JOB, "ESTIMATE_TOTAL",
                DecisionStatus.PENDING)).thenReturn(Optional.of(existing));
        DecisionEntity d = service.raise(JOB, new DecisionRequiredException("ESTIMATE",
                new DecisionRequest("ESTIMATE_TOTAL", "OFERTA", Map.of()), candidates(), "MONEY"));
        assertThat(d).isSameAs(existing);
        verify(decisionDao, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("raise with decision-auto resolves at once with the recommended candidate as AUTO")
    void raiseAuto() {
        GdriveImportDecisionService auto = service(true);
        activeJob(JOB);
        when(decisionDao.findFirstByJobIdAndDecisionCodeAndStatusOrderByIdDesc(JOB, "FLOOR_AREA",
                DecisionStatus.PENDING)).thenReturn(Optional.empty());
        when(decisionDao.saveAndFlush(any(DecisionEntity.class))).thenAnswer(i -> {
            DecisionEntity e = i.getArgument(0);
            e.setId(DECISION);
            return e;
        });
        when(decisionDao.resolvePending(eq(DECISION), eq("OFERTA_PRICED_SUM"), eq(new BigDecimal("1200.50")),
                eq(5L), eq("AUTO"), any())).thenReturn(1);

        auto.raise(JOB, new DecisionRequiredException("ROOMS",
                new DecisionRequest("FLOOR_AREA", "WYMIARY", Map.of()), candidates(), "AREA"));

        verify(decisionDao).resolvePending(eq(DECISION), eq("OFERTA_PRICED_SUM"), eq(new BigDecimal("1200.50")),
                eq(5L), eq("AUTO"), any());
    }

    @Test
    @DisplayName("two pending decisions per job are allowed: one per code")
    void onePerCode() {
        when(decisionDao.findFirstByJobIdAndDecisionCodeAndStatusOrderByIdDesc(JOB, "ESTIMATE_TOTAL",
                DecisionStatus.PENDING)).thenReturn(Optional.of(pending()));
        when(decisionDao.findFirstByJobIdAndDecisionCodeAndStatusOrderByIdDesc(JOB, "FLOOR_AREA",
                DecisionStatus.PENDING)).thenReturn(Optional.empty());
        when(decisionDao.saveAndFlush(any(DecisionEntity.class))).thenAnswer(i -> i.getArgument(0));

        DecisionEntity d = service.raise(JOB, new DecisionRequiredException("ROOMS",
                new DecisionRequest("FLOOR_AREA", "WYMIARY", Map.of()), candidates(), "AREA"));

        assertThat(d.getDecisionCode()).isEqualTo("FLOOR_AREA");
        verify(decisionDao).saveAndFlush(any());
    }

    @Test
    @DisplayName("resolvedFor reads the RESOLVED decision of the code; expire delegates to the DAO")
    void resolvedForAndExpire() {
        DecisionEntity r = pending();
        r.setStatus(DecisionStatus.RESOLVED);
        when(decisionDao.findFirstByJobIdAndDecisionCodeAndStatusOrderByIdDesc(JOB, "ESTIMATE_TOTAL",
                DecisionStatus.RESOLVED)).thenReturn(Optional.of(r));
        when(decisionDao.expirePending(eq(JOB), any())).thenReturn(2);

        assertThat(service.resolvedFor(JOB, "ESTIMATE_TOTAL")).containsSame(r);
        assertThat(service.resolvedFor(JOB, "FLOOR_AREA")).isEmpty();
        assertThat(service.expire(JOB)).isEqualTo(2);
    }

    @Test
    @DisplayName("no ABAC resource or resources seed is added for the decisions table")
    void noResourceSeedForDecisions() throws IOException {
        Path dir = Path.of("database_files/changesets");
        if (!Files.isDirectory(dir)) {
            dir = Path.of("foremen-backend/database_files/changesets");
        }
        try (Stream<Path> files = Files.list(dir)) {
            for (Path f : files.filter(p -> p.getFileName().toString().endsWith(".xml")).toList()) {
                String xml = Files.readString(f);
                boolean seedsResources = xml.contains("INTO resources") || xml.contains("tableName=\"resources\"");
                assertThat(seedsResources && xml.toUpperCase().contains("GDRIVE_IMPORT_DECISION"))
                        .as("%s seeds a resource for the decisions table", f.getFileName()).isFalse();
            }
        }
        assertThat(Files.readString(dir.resolve("422-gdrive-import-decisions.xml"))).doesNotContain("INTO resources");
    }

    @Test
    @DisplayName("DecisionRequiredException carries section, request, candidates and unit")
    void exceptionCarries() {
        DecisionRequest req = new DecisionRequest("FLOOR_AREA", "WYMIARY", Map.of());
        DecisionRequiredException e = new DecisionRequiredException("ROOMS", req, candidates(), "AREA");
        assertThat(e.section()).isEqualTo("ROOMS");
        assertThat(e.request()).isSameAs(req);
        assertThat(e.unit()).isEqualTo("AREA");
        assertThatThrownBy(() -> {
            throw e;
        }).hasStackTraceContaining("FLOOR_AREA").isInstanceOf(RuntimeException.class);
    }
}
