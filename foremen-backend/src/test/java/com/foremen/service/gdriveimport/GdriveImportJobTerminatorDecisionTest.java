package com.foremen.service.gdriveimport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDateTime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.ObjectProvider;

import com.foremen.dao.DecisionDao;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.GdriveImportSectionDao;
import com.foremen.dao.model.GdriveImportSectionStage;
import com.foremen.dao.model.GdriveImportSectionStatus;
import com.foremen.dao.model.GdriveImportStatus;

/**
 * FOR-05-04c task 21.8 (Requirements 24.5, 24.6, 24.7, 24.15) - the terminator's pause, cancel and fail paths
 * with decisions.
 */
class GdriveImportJobTerminatorDecisionTest {

    private static final Long JOB = 5L;

    private GdriveImportJobDao jobDao;
    private GdriveImportSectionDao sectionDao;
    private DecisionDao decisionDao;
    private GdriveImportJobTerminator terminator;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        jobDao = mock(GdriveImportJobDao.class);
        sectionDao = mock(GdriveImportSectionDao.class);
        decisionDao = mock(DecisionDao.class);
        terminator = new GdriveImportJobTerminator(jobDao, sectionDao, mock(GdriveImportTempFiles.class),
                mock(ObjectProvider.class));
        terminator.setDecisionDao(decisionDao);
    }

    @Test
    void pauseIfAwaitingDecisionReturnsTheStatusConditionalUpdateCount() {
        when(jobDao.pauseForDecision(eq(JOB), any(Instant.class))).thenReturn(1, 0);

        assertThat(terminator.pauseIfAwaitingDecision(JOB)).isEqualTo(1);
        assertThat(terminator.pauseIfAwaitingDecision(JOB)).as("already paused, answered or ended").isZero();
    }

    @Test
    void cancelExpiresDecisionsAndEndsPausedSectionsAsCancelled() {
        when(jobDao.requestCancel(eq(JOB), any())).thenReturn(1);

        terminator.cancel(JOB);

        InOrder order = inOrder(decisionDao, sectionDao);
        order.verify(decisionDao).expirePending(eq(JOB), any(Instant.class));
        order.verify(sectionDao).terminateAll(eq(JOB), eq(GdriveImportSectionStatus.WAITING),
                eq(GdriveImportSectionStatus.SKIPPED), eq(GdriveImportSectionStage.SKIPPED),
                eq(GdriveImportErrors.SKIPPED_JOB_ENDED), any(LocalDateTime.class));
        order.verify(sectionDao).terminateAll(eq(JOB), eq(GdriveImportSectionStatus.AWAITING_DECISION),
                eq(GdriveImportSectionStatus.CANCELLED), eq(GdriveImportSectionStage.CANCELLED), isNull(),
                any(LocalDateTime.class));
    }

    @Test
    void cancelOfAnEndedJobTouchesNothing() {
        when(jobDao.requestCancel(eq(JOB), any())).thenReturn(0);

        assertThat(terminator.cancel(JOB)).isZero();

        verify(decisionDao, never()).expirePending(any(), any());
        verify(sectionDao, never()).terminateAll(any(), any(), any(), any(), any(), any());
    }

    @Test
    void failExpiresDecisionsAndFailsPausedSectionsWithTheReason() {
        terminator.fail(JOB, GdriveImportErrors.DECISION_TIMEOUT);

        verify(decisionDao).expirePending(eq(JOB), any(Instant.class));
        verify(sectionDao).terminateAll(eq(JOB), eq(GdriveImportSectionStatus.AWAITING_DECISION),
                eq(GdriveImportSectionStatus.FAILED), eq(GdriveImportSectionStage.FAILED),
                eq(GdriveImportErrors.DECISION_TIMEOUT), any(LocalDateTime.class));
        verify(jobDao).terminateIfAllSectionsTerminal(eq(JOB), eq(GdriveImportStatus.FAILED),
                eq(GdriveImportErrors.DECISION_TIMEOUT), any(LocalDateTime.class), any(), any());
    }

    @Test
    void cancelAndFailWorkWithoutADecisionDao() {
        GdriveImportJobTerminator plain = new GdriveImportJobTerminator(jobDao, sectionDao,
                mock(GdriveImportTempFiles.class), null);
        when(jobDao.requestCancel(eq(JOB), any())).thenReturn(1);

        plain.cancel(JOB);
        plain.fail(JOB, GdriveImportErrors.INTERRUPTED);

        verify(decisionDao, never()).expirePending(any(), any());
    }
}
