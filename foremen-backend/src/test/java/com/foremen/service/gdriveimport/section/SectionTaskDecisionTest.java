package com.foremen.service.gdriveimport.section;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import com.foremen.dao.model.DecisionEntity;
import com.foremen.dao.model.DecisionStatus;
import com.foremen.dao.model.GdriveImportSectionStage;
import com.foremen.dao.model.GdriveImportSectionStatus;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.decision.DecisionCandidates;
import com.foremen.service.gdriveimport.decision.DecisionRequiredException;
import com.foremen.service.gdriveimport.decision.GdriveImportDecisionService;
import com.foremen.service.gdriveimport.parse.DecisionRequest;

/**
 * FOR-05-04c task 21.4 (Requirements 24.2, 24.9, 24.10, 24.13) - {@code precheck} and the pause in
 * {@link SectionTask}.
 */
class SectionTaskDecisionTest {

    private static final GdriveImportSectionCode CODE = GdriveImportSectionCode.ROOMS;

    /** Records the order of the calls and throws from {@code precheck} until the decision counts as resolved. */
    private static final class Writer implements SectionWriter<Integer> {
        final List<String> calls = new ArrayList<>();
        boolean needsDecision = true;

        @Override
        public GdriveImportSectionCode code() {
            return CODE;
        }

        @Override
        public void precheck(SectionContext context) {
            calls.add("precheck");
            if (needsDecision) {
                var candidate = new DecisionCandidates.Candidate("A", List.of("A"), java.math.BigDecimal.ONE,
                        "Wymiary", null);
                throw new DecisionRequiredException("ROOMS",
                        new DecisionRequest("FLOOR_AREA", "WYMIARY", Map.of()),
                        new DecisionCandidates.Result(List.of(candidate), candidate), "AREA");
            }
        }

        @Override
        public DeletePlan delete(SectionContext context) {
            calls.add("delete");
            return DeletePlan.empty();
        }

        @Override
        public Integer parse(SectionContext context) {
            calls.add("parse");
            return 1;
        }

        @Override
        public int total(Integer parsed) {
            return parsed;
        }

        @Override
        public UnitOutcome writeUnit(SectionContext context, Integer parsed, int index) {
            calls.add("write");
            return UnitOutcome.SUCCEEDED;
        }
    }

    private final InMemorySectionStore store = new InMemorySectionStore(CODE) {
        @Override
        public boolean awaitDecision(Long jobId, String code) {
            rows.get(code).status = GdriveImportSectionStatus.AWAITING_DECISION;
            rows.get(code).stage = GdriveImportSectionStage.AWAITING_DECISION;
            return true;
        }

        @Override
        public boolean resumeDecision(Long jobId, String code) {
            rows.get(code).status = GdriveImportSectionStatus.WAITING;
            rows.get(code).stage = GdriveImportSectionStage.WAITING;
            return true;
        }
    };
    private final GdriveImportDecisionService decisions = mock(GdriveImportDecisionService.class);
    private final AtomicInteger ended = new AtomicInteger();
    private final Writer writer = new Writer();

    private static DecisionEntity entity(DecisionStatus status) {
        DecisionEntity d = new DecisionEntity();
        d.setStatus(status);
        return d;
    }

    private void run() {
        Authentication auth = new UsernamePasswordAuthenticationToken("42", null,
                List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
        new SectionTask(store, writer, store.job, Path.of("wb.xlsx"), new ParseCache(g -> null), auth,
                c -> () -> { }, 20, ended::incrementAndGet, decisions).run();
    }

    @Test
    void pendingDecisionPausesTheSectionBeforeAnyDeleteOrWriteAndWithoutFinish() {
        when(decisions.raise(any(Long.class), any(DecisionRequiredException.class)))
                .thenReturn(entity(DecisionStatus.PENDING));
        when(decisions.resolvedFor(any(), any())).thenReturn(Optional.empty());

        run();

        assertThat(writer.calls).containsExactly("precheck");
        InMemorySectionStore.Row row = store.row(CODE);
        assertThat(row.status).isEqualTo(GdriveImportSectionStatus.AWAITING_DECISION);
        assertThat(row.report).isNull();
        assertThat(ended).hasValue(1); // the coordinator is told so it can re-evaluate
    }

    @Test
    void autoResolvedDecisionContinuesWithoutAwaitDecision() {
        when(decisions.raise(any(Long.class), any(DecisionRequiredException.class))).thenAnswer(i -> {
            writer.needsDecision = false; // the resolved decision is now readable by precheck
            return entity(DecisionStatus.RESOLVED);
        });

        run();

        assertThat(writer.calls).containsExactly("precheck", "precheck", "parse", "write");
        assertThat(store.row(CODE).status).isEqualTo(GdriveImportSectionStatus.COMPLETED);
        verify(decisions, never()).resolvedFor(any(), any());
    }

    @Test
    void answerBetweenRaiseAndAwaitDecisionUndoesThePause() {
        when(decisions.raise(any(Long.class), any(DecisionRequiredException.class)))
                .thenReturn(entity(DecisionStatus.PENDING));
        when(decisions.resolvedFor(any(), any())).thenReturn(Optional.of(entity(DecisionStatus.RESOLVED)));

        run();

        assertThat(store.row(CODE).status).isEqualTo(GdriveImportSectionStatus.WAITING);
        assertThat(writer.calls).containsExactly("precheck");
    }

    @Test
    void deleteImportedDoesNotCallPrecheck() {
        var job = new GdriveImportSectionStore.JobInfo(7L, 70L, 42L, "ADMIN", "file-1", false,
                com.foremen.dao.model.GdriveImportMode.DELETE_IMPORTED, null);
        Authentication auth = new UsernamePasswordAuthenticationToken("42", null, List.of());
        new SectionTask(store, writer, job, null, new ParseCache(g -> null), auth, c -> () -> { }, 20, ended::incrementAndGet,
                decisions).run();

        assertThat(writer.calls).containsExactly("delete");
    }
}
