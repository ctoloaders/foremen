package com.foremen.service.gdriveimport.action;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;

import com.foremen.dao.model.GdriveImportMode;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.action.GdriveImportActionPreviewService.Preview;
import com.foremen.service.gdriveimport.section.DeletePlan;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionWriter;
import com.foremen.service.gdriveimport.section.UnitOutcome;

/** FOR-05-04c task 12.6 (Requirements 18.2, 18.3) - the preview plans deletes and never executes them. */
@DisplayName("GdriveImportActionPreviewService")
class GdriveImportActionPreviewServiceTest {

    @SuppressWarnings("unchecked")
    private static ObjectProvider<SectionWriter<?>> providerOf(SectionWriter<?>... writers) {
        ObjectProvider<SectionWriter<?>> p = mock(ObjectProvider.class);
        when(p.orderedStream()).thenAnswer(i -> Stream.of(writers));
        return p;
    }

    private static SectionWriter<Object> writer(GdriveImportSectionCode code, AtomicInteger executed) {
        @SuppressWarnings("unchecked")
        SectionWriter<Object> w = mock(SectionWriter.class);
        when(w.code()).thenReturn(code);
        when(w.delete(any(SectionContext.class))).thenReturn(DeletePlan.of(3,
                List.of(DeletePlan.KeptRecord.editedAfterImport("ROOM", 9L)), i -> {
                    executed.incrementAndGet();
                    return UnitOutcome.SUCCEEDED;
                }));
        return w;
    }

    @Test
    @DisplayName("DELETE_IMPORTED: counts come from the plan, deleteUnit is never called, refusals are listed")
    void deletionCountsWithoutExecution() {
        GdriveImportActionService actions = mock(GdriveImportActionService.class);
        List<GdriveImportSectionCode> targets = List.of(GdriveImportSectionCode.ROOMS,
                GdriveImportSectionCode.TEAM);
        when(actions.validateRequest(10L, GdriveImportMode.DELETE_IMPORTED, targets)).thenReturn(targets);
        when(actions.hasActiveJob(10L)).thenReturn(false);
        when(actions.evaluateSection(10L, GdriveImportMode.DELETE_IMPORTED, GdriveImportSectionCode.ROOMS))
                .thenThrow(new ForemenApiException(HttpStatus.CONFLICT, SectionActionRules.BLOCKED_BY_DEPENDENTS)
                        .withParams(Map.of("section", "ROOMS", "sections", List.of("ESTIMATE"))));
        when(actions.evaluateSection(10L, GdriveImportMode.DELETE_IMPORTED, GdriveImportSectionCode.TEAM))
                .thenReturn(GdriveImportMode.DELETE_IMPORTED);
        AtomicInteger executed = new AtomicInteger();

        Preview p = new GdriveImportActionPreviewService(actions, providerOf(
                writer(GdriveImportSectionCode.ROOMS, executed), writer(GdriveImportSectionCode.TEAM, executed)))
                .preview(7L, 10L, GdriveImportMode.DELETE_IMPORTED, targets);

        assertThat(executed).hasValue(0);
        assertThat(p.sections()).hasSize(2);
        assertThat(p.sections().get(0).allowed()).isFalse();
        assertThat(p.sections().get(0).refusalCode()).isEqualTo(SectionActionRules.BLOCKED_BY_DEPENDENTS);
        assertThat(p.sections().get(0).blockedBy()).containsExactly("ESTIMATE");
        assertThat(p.sections().get(1).allowed()).isTrue();
        assertThat(p.blockedBy()).containsExactly("ESTIMATE");
        assertThat(p.deletionCounts()).containsOnlyKeys("ROOMS", "TEAM");
        assertThat(p.deletionCounts().get("TEAM").toDelete()).isEqualTo(3);
        assertThat(p.deletionCounts().get("TEAM").kept()).isEqualTo(1);
    }

    @Test
    @DisplayName("IMPORT_ONLY: no delete plan is asked for; an upstream refusal lists the missing sections")
    void nonDestructiveMode() {
        GdriveImportActionService actions = mock(GdriveImportActionService.class);
        List<GdriveImportSectionCode> targets = List.of(GdriveImportSectionCode.ESTIMATE);
        when(actions.validateRequest(10L, GdriveImportMode.IMPORT_ONLY, targets)).thenReturn(targets);
        when(actions.hasActiveJob(10L)).thenReturn(true);
        when(actions.evaluateSection(eq(10L), eq(GdriveImportMode.IMPORT_ONLY), any()))
                .thenThrow(new ForemenApiException(HttpStatus.CONFLICT, SectionActionRules.UPSTREAM_MISSING)
                        .withParams(Map.of("section", "ESTIMATE", "sections", List.of("ROOMS"))));
        SectionWriter<Object> w = writer(GdriveImportSectionCode.ESTIMATE, new AtomicInteger());

        Preview p = new GdriveImportActionPreviewService(actions, providerOf(w))
                .preview(7L, 10L, GdriveImportMode.IMPORT_ONLY, targets);

        verify(w, never()).delete(any());
        assertThat(p.activeJob()).isTrue();
        assertThat(p.deletionCounts()).isEmpty();
        assertThat(p.missingUpstream()).containsExactly("ROOMS");
        assertThat(p.sections().get(0).missingUpstream()).containsExactly("ROOMS");
    }
}
