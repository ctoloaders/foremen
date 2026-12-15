package com.foremen.service.gdriveimport.section;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.foremen.dao.model.DecisionEntity;
import com.foremen.dao.model.DecisionStatus;
import com.foremen.dao.model.GdriveImportSectionStatus;
import com.foremen.service.gdriveimport.DriveClient;
import com.foremen.service.gdriveimport.GdriveImportJobTerminator;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.GdriveImportTempFiles;
import com.foremen.service.gdriveimport.decision.DecisionCandidates;
import com.foremen.service.gdriveimport.decision.DecisionRequiredException;
import com.foremen.service.gdriveimport.decision.GdriveImportDecisionService;
import com.foremen.service.gdriveimport.parse.DecisionRequest;

/**
 * FOR-05-04c task 21.8 (Requirements 24.5, 24.6, 24.7, 24.12, 24.13) - the coordinator with a store whose
 * {@code ESTIMATE} section needs a decision: the section pauses, independent sections still run, dependents
 * stay {@code WAITING}, the job pauses, and an answer makes the section run again.
 */
class GdriveImportCoordinatorPauseTest {

    private static final GdriveImportSectionCode PAUSING = GdriveImportSectionCode.ESTIMATE;

    @TempDir
    Path tmp;

    private final InMemorySectionStore store = new InMemorySectionStore();
    private final List<String> events = Collections.synchronizedList(new ArrayList<>());
    private final AtomicInteger pauseChecks = new AtomicInteger();
    private final AtomicInteger jobPaused = new AtomicInteger();
    private final AtomicBoolean jobPausedFlag = new AtomicBoolean();
    private final AtomicBoolean jobFinished = new AtomicBoolean();
    /** The user's answer: while false, the pausing writer's precheck asks for the decision. */
    private final AtomicBoolean answered = new AtomicBoolean();
    private final GdriveImportDecisionService decisions = mock(GdriveImportDecisionService.class);

    private final GdriveImportJobTerminator terminator = new GdriveImportJobTerminator(null, null, null, null) {
        @Override
        public int finish(Long jobId) {
            if (store.allTerminal()) {
                jobFinished.set(true);
                return 1;
            }
            return 0;
        }

        @Override
        public int pauseIfAwaitingDecision(Long jobId) {
            pauseChecks.incrementAndGet();
            boolean awaiting;
            boolean running;
            synchronized (store.rows) {
                awaiting = store.rows.values().stream()
                        .anyMatch(r -> r.status == GdriveImportSectionStatus.AWAITING_DECISION);
                running = store.rows.values().stream().anyMatch(r -> r.status == GdriveImportSectionStatus.RUNNING);
            }
            if (awaiting && !running && jobPausedFlag.compareAndSet(false, true)) { // status-conditional
                jobPaused.incrementAndGet();
                return 1;
            }
            return 0;
        }

        @Override
        public int fail(Long jobId, String reason) {
            events.add("jobFailed:" + reason);
            return 1;
        }
    };

    private SectionWriter<Integer> writer(GdriveImportSectionCode code) {
        return new SectionWriter<>() {
            @Override
            public GdriveImportSectionCode code() {
                return code;
            }

            @Override
            public void precheck(SectionContext context) {
                if (code == PAUSING && !answered.get()) {
                    events.add("precheck-asks");
                    var candidate = new DecisionCandidates.Candidate("OFERTA_LINES_SUM", List.of("OFERTA_LINES_SUM"),
                            BigDecimal.TEN, "Oferta", null);
                    throw new DecisionRequiredException("ESTIMATE",
                            new DecisionRequest("ESTIMATE_TOTAL", "OFERTA", Map.of()),
                            new DecisionCandidates.Result(List.of(candidate), candidate), "MONEY");
                }
            }

            @Override
            public Integer parse(SectionContext ctx) {
                events.add("start:" + code);
                return 1;
            }

            @Override
            public int total(Integer parsed) {
                return parsed;
            }

            @Override
            public UnitOutcome writeUnit(SectionContext ctx, Integer parsed, int index) {
                events.add("end:" + code);
                return UnitOutcome.SUCCEEDED;
            }
        };
    }

    private GdriveImportCoordinator coordinator() {
        GdriveImportTempFiles tempFiles = mock(GdriveImportTempFiles.class);
        when(tempFiles.dir(any())).thenReturn(tmp);
        List<SectionWriter<?>> writers = new ArrayList<>();
        for (GdriveImportSectionCode c : GdriveImportSectionCode.values()) {
            writers.add(writer(c));
        }
        GdriveImportCoordinator c = new GdriveImportCoordinator(store, mock(DriveClient.class), tempFiles,
                terminator, Runnable::run, Runnable::run, x -> () -> { }, wb -> new ParseCache(g -> null), 20,
                writers);
        c.setDecisions(decisions);
        when(decisions.raise(any(Long.class), any(DecisionRequiredException.class))).thenAnswer(i -> {
            DecisionEntity d = new DecisionEntity();
            d.setStatus(DecisionStatus.PENDING);
            return d;
        });
        when(decisions.resolvedFor(any(), any())).thenReturn(Optional.empty());
        return c;
    }

    private GdriveImportSectionStatus status(GdriveImportSectionCode code) {
        return store.row(code).status;
    }

    @Test
    void pausedSectionLetsIndependentSectionsRunKeepsDependentsWaitingAndPausesTheJob() {
        coordinator().run(7L);

        assertThat(status(PAUSING)).isEqualTo(GdriveImportSectionStatus.AWAITING_DECISION);
        for (GdriveImportSectionCode independent : List.of(GdriveImportSectionCode.PROJECT,
                GdriveImportSectionCode.ROOMS, GdriveImportSectionCode.TEAM, GdriveImportSectionCode.MATERIALS,
                GdriveImportSectionCode.DELIVERIES)) {
            assertThat(status(independent)).as(independent.name()).isEqualTo(GdriveImportSectionStatus.COMPLETED);
        }
        for (GdriveImportSectionCode dependent : List.of(GdriveImportSectionCode.OFFER,
                GdriveImportSectionCode.ANNEXES, GdriveImportSectionCode.PAYMENTS,
                GdriveImportSectionCode.SCHEDULE, GdriveImportSectionCode.WORK_REPORTS)) {
            assertThat(status(dependent)).as(dependent.name()).isEqualTo(GdriveImportSectionStatus.WAITING);
        }
        assertThat(events).doesNotContain("start:" + PAUSING, "start:OFFER");
        assertThat(jobPaused.get()).as("job paused once the last running section ended").isEqualTo(1);
        assertThat(jobFinished).isFalse();
    }

    @Test
    void answerAfterThePauseRunsTheSectionAndItsDependentsToTheEnd() {
        GdriveImportCoordinator c = coordinator();
        c.run(7L);
        assertThat(status(PAUSING)).isEqualTo(GdriveImportSectionStatus.AWAITING_DECISION);

        answered.set(true);
        assertThat(store.answer(PAUSING)).isTrue(); // the endpoint resets the section, then dispatches again
        c.run(7L);

        assertThat(store.allTerminal()).isTrue();
        assertThat(status(PAUSING)).isEqualTo(GdriveImportSectionStatus.COMPLETED);
        assertThat(status(GdriveImportSectionCode.WORK_REPORTS)).isEqualTo(GdriveImportSectionStatus.COMPLETED);
        assertThat(jobFinished).isTrue();
    }

    @Test
    void sectionAnsweredWhileItsTaskWasPausingIsSubmittedAgainByTheSameRun() {
        GdriveImportCoordinator c = coordinator();
        // the answer lands between raise and awaitDecision: SectionTask undoes the pause itself
        when(decisions.resolvedFor(any(), any())).thenAnswer(i -> {
            answered.set(true);
            return Optional.of(new DecisionEntity());
        });

        c.run(7L);

        assertThat(events.stream().filter("precheck-asks"::equals)).hasSize(1);
        assertThat(store.allTerminal()).as("onSectionEnded resubmitted the WAITING section").isTrue();
        assertThat(status(PAUSING)).isEqualTo(GdriveImportSectionStatus.COMPLETED);
        assertThat(jobFinished).isTrue();
    }

    @Test
    void failedPauseCheckDoesNotFailTheJob() {
        GdriveImportJobTerminator throwing = new GdriveImportJobTerminator(null, null, null, null) {
            @Override
            public int finish(Long jobId) {
                return 0;
            }

            @Override
            public int pauseIfAwaitingDecision(Long jobId) {
                throw new IllegalStateException("db down");
            }

            @Override
            public int fail(Long jobId, String reason) {
                events.add("jobFailed:" + reason);
                return 1;
            }
        };
        GdriveImportTempFiles tempFiles = mock(GdriveImportTempFiles.class);
        when(tempFiles.dir(any())).thenReturn(tmp);
        List<SectionWriter<?>> writers = new ArrayList<>();
        for (GdriveImportSectionCode code : GdriveImportSectionCode.values()) {
            writers.add(writer(code));
        }
        GdriveImportCoordinator failing = new GdriveImportCoordinator(store, mock(DriveClient.class), tempFiles,
                throwing, Runnable::run, Runnable::run, x -> () -> { }, wb -> new ParseCache(g -> null), 20,
                writers);
        failing.setDecisions(decisions);
        when(decisions.raise(any(Long.class), any(DecisionRequiredException.class))).thenAnswer(i -> {
            DecisionEntity d = new DecisionEntity();
            d.setStatus(DecisionStatus.PENDING);
            return d;
        });
        when(decisions.resolvedFor(any(), any())).thenReturn(Optional.empty());

        failing.run(7L);

        assertThat(events).noneMatch(e -> e.startsWith("jobFailed"));
        assertThat(status(PAUSING)).isEqualTo(GdriveImportSectionStatus.AWAITING_DECISION);
    }
}
