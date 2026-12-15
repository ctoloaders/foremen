package com.foremen.service.gdriveimport;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.foremen.dao.DecisionDao;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.GdriveImportSectionDao;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.GdriveImportSectionEntity;
import com.foremen.dao.model.GdriveImportSectionStage;
import com.foremen.dao.model.GdriveImportSectionStatus;
import com.foremen.dao.model.GdriveImportStatus;
import com.foremen.service.gdriveimport.review.ReviewPublisher;

import lombok.extern.slf4j.Slf4j;

/**
 * FOR-05-04b (Requirements 3.2, 3.5, 3.6, 18.4; design B1) — the single place that performs terminal job
 * transitions, used by the coordinator, cancel and the sweep, in the pattern of
 * {@code RoomsImportJobTerminator}. Each call is a status-conditional update in its own
 * {@code REQUIRES_NEW} transaction and returns the affected rows: {@code 1} for the caller that won,
 * {@code 0} when the job is already terminal, gone, or still has an open section.
 *
 * <p>The project lock is derived from the job row, so the same update lifts it. The notification and the
 * temp-directory cleanup run only after a won update commits.
 */
@Slf4j
@Component
public class GdriveImportJobTerminator {

    private static final List<GdriveImportSectionStatus> OPEN =
            List.of(GdriveImportSectionStatus.WAITING, GdriveImportSectionStatus.RUNNING,
                    GdriveImportSectionStatus.AWAITING_DECISION);

    private final GdriveImportJobDao jobDao;
    private final GdriveImportSectionDao sectionDao;
    private final GdriveImportTempFiles tempFiles;
    private final ObjectProvider<GdriveImportNotificationHook> notificationHook;

    /** Builds the review before the terminal update; optional so the terminator works without it. */
    private ReviewPublisher reviewPublisher;

    @Autowired(required = false)
    public void setReviewPublisher(ReviewPublisher reviewPublisher) {
        this.reviewPublisher = reviewPublisher;
    }

    /** FOR-05-04c: expires the pending decisions of a cancelled or failed job; optional like the review. */
    private DecisionDao decisionDao;

    @Autowired(required = false)
    public void setDecisionDao(DecisionDao decisionDao) {
        this.decisionDao = decisionDao;
    }

    public GdriveImportJobTerminator(GdriveImportJobDao jobDao, GdriveImportSectionDao sectionDao,
                                     GdriveImportTempFiles tempFiles,
                                     ObjectProvider<GdriveImportNotificationHook> notificationHook) {
        this.jobDao = jobDao;
        this.sectionDao = sectionDao;
        this.tempFiles = tempFiles;
        this.notificationHook = notificationHook;
    }

    /**
     * Ends the job when every section is terminal: the status follows the sections (cancel flag →
     * {@code CANCELLED}; {@code ROOMS} or {@code ESTIMATE} not completed → {@code FAILED}; any other
     * section not plainly completed → {@code COMPLETED_WITH_WARNINGS}; otherwise {@code COMPLETED}).
     *
     * @return affected rows (0 or 1); 0 while any section is {@code WAITING} or {@code RUNNING}
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int finish(Long jobId) {
        return finishInTransaction(jobId);
    }

    /**
     * Cancel: sets the flag, ends every {@code WAITING} section as {@code SKIPPED}, then tries to end the
     * job. Running sections end themselves at the next unit and call {@link #finish} again.
     *
     * @return affected rows of the terminal update (0 while a section is still running)
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int cancel(Long jobId) {
        if (jobDao.requestCancel(jobId, GdriveImportStatus.ACTIVE) == 0) {
            return 0;
        }
        LocalDateTime now = LocalDateTime.now();
        expireDecisions(jobId);
        sectionDao.terminateAll(jobId, GdriveImportSectionStatus.WAITING, GdriveImportSectionStatus.SKIPPED,
                GdriveImportSectionStage.SKIPPED, GdriveImportErrors.SKIPPED_JOB_ENDED, now);
        // FOR-05-04c (Requirement 24.6): a paused section has no task to end it, so cancel ends it
        sectionDao.terminateAll(jobId, GdriveImportSectionStatus.AWAITING_DECISION,
                GdriveImportSectionStatus.CANCELLED, GdriveImportSectionStage.CANCELLED, null, now);
        return finishInTransaction(jobId);
    }

    /**
     * FOR-05-04c (Requirements 24.5, 24.7; design G3): the job goes {@code RUNNING} to
     * {@code AWAITING_DECISION} when a section awaits a decision, no section runs and a decision is still
     * {@code PENDING}. Status-conditional, so a concurrent answer, cancel or end is never overwritten.
     *
     * @return affected rows (0 or 1)
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int pauseIfAwaitingDecision(Long jobId) {
        return jobDao.pauseForDecision(jobId, java.time.Instant.now());
    }

    private void expireDecisions(Long jobId) {
        if (decisionDao != null) {
            decisionDao.expirePending(jobId, java.time.Instant.now());
        }
    }

    /**
     * Fails the job (sweep, restart): running sections {@code FAILED}, waiting sections {@code SKIPPED},
     * then the job {@code FAILED} with {@code reason}; the lock is lifted by the same transaction.
     *
     * @return affected rows (0 or 1)
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int fail(Long jobId, String reason) {
        LocalDateTime now = LocalDateTime.now();
        String code = truncate(reason, 120);
        expireDecisions(jobId);
        sectionDao.terminateAll(jobId, GdriveImportSectionStatus.AWAITING_DECISION,
                GdriveImportSectionStatus.FAILED, GdriveImportSectionStage.FAILED, code, now);
        sectionDao.terminateAll(jobId, GdriveImportSectionStatus.RUNNING, GdriveImportSectionStatus.FAILED,
                GdriveImportSectionStage.FAILED, code, now);
        sectionDao.terminateAll(jobId, GdriveImportSectionStatus.WAITING, GdriveImportSectionStatus.SKIPPED,
                GdriveImportSectionStage.SKIPPED, code, now);
        publishReview(jobId, GdriveImportStatus.FAILED, sectionDao.findByJobIdOrderByIdAsc(jobId));
        int updated = jobDao.terminateIfAllSectionsTerminal(jobId, GdriveImportStatus.FAILED, code, now,
                GdriveImportStatus.ACTIVE, OPEN);
        if (updated == 1) {
            afterCommitFinished(jobId, GdriveImportStatus.FAILED, code);
        }
        return updated;
    }

    /** Builds the review before the terminal update (Requirement 22.1); a failure never blocks the end. */
    private void publishReview(Long jobId, GdriveImportStatus status, List<GdriveImportSectionEntity> sections) {
        if (reviewPublisher == null || sections.stream().anyMatch(s -> !s.getStatus().isTerminal())) {
            return;
        }
        try {
            reviewPublisher.publish(jobId, status, sections);
        } catch (RuntimeException e) {
            log.warn("Gdrive import {}: review build failed: {}", jobId, e.getMessage());
        }
    }

    private int finishInTransaction(Long jobId) {
        GdriveImportJobEntity job = jobDao.findById(jobId).orElse(null);
        if (job == null || job.getStatus() == null || job.getStatus().isTerminal()) {
            return 0;
        }
        List<GdriveImportSectionEntity> sections = sectionDao.findByJobIdOrderByIdAsc(jobId);
        if (sections.stream().anyMatch(s -> !s.getStatus().isTerminal())) {
            return 0;
        }
        GdriveImportStatus status = resolveStatus(job, sections);
        String failureCode = status == GdriveImportStatus.FAILED ? failureCodeOf(sections) : null;
        publishReview(jobId, status, sections);
        int updated = jobDao.terminateIfAllSectionsTerminal(jobId, status, failureCode, LocalDateTime.now(),
                GdriveImportStatus.ACTIVE, OPEN);
        if (updated == 1) {
            afterCommitFinished(jobId, status, failureCode);
        }
        return updated;
    }

    static GdriveImportStatus resolveStatus(GdriveImportJobEntity job, List<GdriveImportSectionEntity> sections) {
        if (job.isCancelRequested()) {
            return GdriveImportStatus.CANCELLED;
        }
        for (GdriveImportSectionEntity s : sections) {
            boolean essential = GdriveImportSectionCode.ROOMS.name().equals(s.getCode())
                    || GdriveImportSectionCode.ESTIMATE.name().equals(s.getCode());
            if (essential && s.getStatus() != GdriveImportSectionStatus.COMPLETED
                    && s.getStatus() != GdriveImportSectionStatus.COMPLETED_WITH_WARNINGS) {
                return GdriveImportStatus.FAILED;
            }
        }
        boolean clean = sections.stream().allMatch(s -> s.getStatus() == GdriveImportSectionStatus.COMPLETED);
        return clean ? GdriveImportStatus.COMPLETED : GdriveImportStatus.COMPLETED_WITH_WARNINGS;
    }

    private static String failureCodeOf(List<GdriveImportSectionEntity> sections) {
        return sections.stream()
                .filter(s -> GdriveImportSectionCode.ROOMS.name().equals(s.getCode())
                        || GdriveImportSectionCode.ESTIMATE.name().equals(s.getCode()))
                .filter(s -> s.getFailureCode() != null)
                .map(GdriveImportSectionEntity::getFailureCode)
                .findFirst().orElse("error.gdriveImport.parseFailed");
    }

    /** Notification and temp cleanup, after the terminal update commits (or at once with no transaction). */
    private void afterCommitFinished(Long jobId, GdriveImportStatus status, String failureCode) {
        GdriveImportJobEntity job = jobDao.findById(jobId).orElse(null);
        Long projectId = job == null ? null : job.getProjectId();
        Long creatorId = job == null ? null : job.getCreatedById();
        afterCommit(() -> {
            try {
                tempFiles.cleanup(jobId);
            } catch (RuntimeException e) {
                log.warn("Gdrive import {}: temp cleanup failed: {}", jobId, e.getMessage());
            }
            try {
                notificationHook.ifAvailable(h -> h.onFinished(jobId, projectId, creatorId, status, failureCode));
            } catch (RuntimeException e) {
                log.warn("Gdrive import {}: notification failed: {}", jobId, e.getMessage());
            }
        });
    }

    private static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
