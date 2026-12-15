package com.foremen.service.gdriveimport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.model.GdriveImportStatus;

/** FOR-05-04c task 21.8 (Requirements 24.7, 24.15) - the decision-timeout sweep and the restart sweep. */
class GdriveImportSweepServiceDecisionTest {

    private GdriveImportJobDao jobDao;
    private GdriveImportJobTerminator terminator;
    private GdriveImportSweepService sweep;

    @BeforeEach
    void setUp() {
        jobDao = mock(GdriveImportJobDao.class);
        terminator = mock(GdriveImportJobTerminator.class);
        GdriveImportProperties props = new GdriveImportProperties(true, null, 4, 20, DataSize.ofMegabytes(50),
                Duration.ofSeconds(60), Duration.ofHours(2), new java.math.BigDecimal("1.00"),
                new java.math.BigDecimal("0.01"), true, 1000, "python3", "classpath:gdrive-import/parsers",
                false, false);
        sweep = new GdriveImportSweepService(jobDao, terminator, props);
    }

    @Test
    void decisionTimeoutFailsEachTimedOutPausedJobWithTheDecisionTimeoutCode() {
        Instant cutoff = Instant.now();
        when(jobDao.findDecisionTimedOutIds(cutoff)).thenReturn(List.of(1L, 2L));
        when(terminator.fail(any(), eq(GdriveImportErrors.DECISION_TIMEOUT))).thenReturn(1);

        assertThat(sweep.failDecisionTimedOut(cutoff)).isEqualTo(2);

        verify(terminator).fail(1L, GdriveImportErrors.DECISION_TIMEOUT);
        verify(terminator).fail(2L, GdriveImportErrors.DECISION_TIMEOUT);
    }

    @Test
    void jobThatEndedMeanwhileIsNotCountedAndAFailureDoesNotStopTheSweep() {
        Instant cutoff = Instant.now();
        when(jobDao.findDecisionTimedOutIds(cutoff)).thenReturn(List.of(1L, 2L, 3L));
        when(terminator.fail(1L, GdriveImportErrors.DECISION_TIMEOUT)).thenThrow(new IllegalStateException("db"));
        when(terminator.fail(2L, GdriveImportErrors.DECISION_TIMEOUT)).thenReturn(0);
        when(terminator.fail(3L, GdriveImportErrors.DECISION_TIMEOUT)).thenReturn(1);

        assertThat(sweep.failDecisionTimedOut(cutoff)).isEqualTo(1);
    }

    @Test
    void scheduledDecisionSweepSwallowsErrors() {
        when(jobDao.findDecisionTimedOutIds(any())).thenThrow(new IllegalStateException("db"));

        sweep.sweepDecisions(); // must not throw
    }

    @Test
    void restartSweepSelectsOnlyDrivenJobsSoAPausedJobIsLeftAlone() {
        LocalDateTime cutoff = LocalDateTime.now();
        when(jobDao.findStaleIds(cutoff, GdriveImportStatus.IN_PROCESS)).thenReturn(List.of(9L));
        when(terminator.fail(9L, GdriveImportErrors.INTERRUPTED)).thenReturn(1);

        assertThat(sweep.failStale(cutoff, GdriveImportErrors.INTERRUPTED)).isEqualTo(1);

        assertThat(GdriveImportStatus.IN_PROCESS).doesNotContain(GdriveImportStatus.AWAITING_DECISION);
        verify(jobDao, never()).findDecisionTimedOutIds(any());
    }
}
