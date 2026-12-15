package com.foremen.service.gdriveimport;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.model.GdriveImportStatus;

import lombok.extern.slf4j.Slf4j;

/**
 * FOR-05-04b (Requirement 3.6; design D) — recovery sweep, in the pattern of {@code RoomsImportSweepService}.
 *
 * <ul>
 *   <li><b>Startup</b>: the section tasks run in this process, so any job still non-terminal when the
 *       application becomes ready was interrupted by a restart; it is failed with
 *       {@code error.gdriveImport.interrupted}.</li>
 *   <li><b>Schedule</b>: a job non-terminal for longer than {@code job-timeout} (default 2 h) is failed
 *       with {@code error.gdriveImport.timeout}.</li>
 * </ul>
 * Failing a job fails its running sections, skips its waiting sections (no work is started) and lifts the
 * project lock, all through {@link GdriveImportJobTerminator#fail}; the status-conditional update makes a
 * race with a finishing coordinator harmless.
 */
@Slf4j
@Service
public class GdriveImportSweepService {

    private final GdriveImportJobDao jobDao;
    private final GdriveImportJobTerminator terminator;
    private final GdriveImportProperties properties;

    public GdriveImportSweepService(GdriveImportJobDao jobDao, GdriveImportJobTerminator terminator,
                                    GdriveImportProperties properties) {
        this.jobDao = jobDao;
        this.terminator = terminator;
        this.properties = properties;
    }

    /** Restart recovery: fail every job the previous process left non-terminal. */
    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        try {
            failStale(LocalDateTime.now().plusSeconds(1), GdriveImportErrors.INTERRUPTED);
        } catch (RuntimeException e) {
            log.warn("Gdrive import startup sweep failed, skipping this run: {}", e.getMessage());
        }
    }

    @Scheduled(cron = "${foremen.gdrive-import.sweep-cron:0 */5 * * * *}")
    public void sweep() {
        try {
            failStale(LocalDateTime.now().minus(properties.jobTimeout()), GdriveImportErrors.TIMEOUT);
        } catch (RuntimeException e) {
            log.warn("Gdrive import sweep failed, skipping this run: {}", e.getMessage());
        }
    }

    /**
     * FOR-05-04c (Requirement 24.15): fails jobs that waited in {@code AWAITING_DECISION} longer than
     * {@code decision-timeout} with {@code error.gdriveImport.decisionTimeout}; the terminator expires
     * their pending decisions.
     */
    @Scheduled(cron = "${foremen.gdrive-import.sweep-cron:0 */5 * * * *}")
    public void sweepDecisions() {
        try {
            failDecisionTimedOut(Instant.now().minus(properties.decisionTimeout()));
        } catch (RuntimeException e) {
            log.warn("Gdrive import decision sweep failed, skipping this run: {}", e.getMessage());
        }
    }

    /** @return the number of paused jobs failed by this pass */
    public int failDecisionTimedOut(Instant cutoff) {
        return failAll(jobDao.findDecisionTimedOutIds(cutoff), GdriveImportErrors.DECISION_TIMEOUT);
    }

    /**
     * Fails every driven ({@code QUEUED}/{@code RUNNING}) job created before {@code cutoff}; a job paused
     * for a decision is left to {@link #sweepDecisions()}.
     *
     * @return the number of jobs failed by this pass
     */
    public int failStale(LocalDateTime cutoff, String reason) {
        return failAll(jobDao.findStaleIds(cutoff, GdriveImportStatus.IN_PROCESS), reason);
    }

    private int failAll(List<Long> stale, String reason) {
        int failed = 0;
        for (Long id : stale) {
            try {
                if (terminator.fail(id, reason) == 1) {
                    failed++;
                }
            } catch (RuntimeException e) {
                log.warn("Failed to fail stale gdrive import job {} (continuing): {}", id, e.getMessage());
            }
        }
        if (failed > 0) {
            log.info("Gdrive import sweep: failed {} stale job(s) with {}", failed, reason);
        }
        return failed;
    }
}
