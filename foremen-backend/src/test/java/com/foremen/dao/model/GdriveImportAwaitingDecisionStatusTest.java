package com.foremen.dao.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.EnumSet;

import org.junit.jupiter.api.Test;

/**
 * FOR-05-04c task 18.1 (Requirements 24.2, 24.6, 24.7; design G1) — {@code AWAITING_DECISION} in the job,
 * section status and section stage enums.
 */
class GdriveImportAwaitingDecisionStatusTest {

    @Test
    void awaitingDecisionJobIsActiveButNotInProcess() {
        assertThat(GdriveImportStatus.AWAITING_DECISION.isTerminal()).isFalse();
        assertThat(GdriveImportStatus.ACTIVE)
                .containsExactlyInAnyOrder(GdriveImportStatus.QUEUED, GdriveImportStatus.RUNNING,
                        GdriveImportStatus.AWAITING_DECISION);
        assertThat(GdriveImportStatus.IN_PROCESS)
                .containsExactlyInAnyOrder(GdriveImportStatus.QUEUED, GdriveImportStatus.RUNNING);
    }

    @Test
    void activeAndTerminalPartitionTheJobStatuses() {
        EnumSet<GdriveImportStatus> union = EnumSet.noneOf(GdriveImportStatus.class);
        union.addAll(GdriveImportStatus.ACTIVE);
        union.addAll(GdriveImportStatus.TERMINAL);
        assertThat(union).containsExactlyInAnyOrder(GdriveImportStatus.values());
        assertThat(GdriveImportStatus.ACTIVE).doesNotContainAnyElementsOf(GdriveImportStatus.TERMINAL);
        for (GdriveImportStatus s : GdriveImportStatus.values()) {
            assertThat(s.isTerminal()).as(s.name()).isEqualTo(GdriveImportStatus.TERMINAL.contains(s));
        }
    }

    @Test
    void awaitingDecisionSectionIsNonTerminalAndHasAStage() {
        assertThat(GdriveImportSectionStatus.AWAITING_DECISION.isTerminal()).isFalse();
        assertThat(GdriveImportSectionStatus.WAITING.isTerminal()).isFalse();
        assertThat(GdriveImportSectionStatus.RUNNING.isTerminal()).isFalse();
        assertThat(GdriveImportSectionStatus.SKIPPED.isTerminal()).isTrue();
        assertThat(Arrays.asList(GdriveImportSectionStage.values()))
                .containsSubsequence(GdriveImportSectionStage.WRITING, GdriveImportSectionStage.AWAITING_DECISION,
                        GdriveImportSectionStage.COMPLETED);
    }

    @Test
    void newDecisionDefaultsToPending() {
        assertThat(new DecisionEntity().getStatus()).isEqualTo(DecisionStatus.PENDING);
        assertThat(DecisionStatus.values())
                .containsExactly(DecisionStatus.PENDING, DecisionStatus.RESOLVED, DecisionStatus.EXPIRED);
    }
}
