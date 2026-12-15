package com.foremen.service.gdriveimport.section;

import java.util.List;

import com.foremen.dao.model.GdriveImportMode;
import com.foremen.dao.model.GdriveImportSectionStage;
import com.foremen.dao.model.GdriveImportSectionStatus;
import com.foremen.service.gdriveimport.report.ImportReport;

/**
 * FOR-05-04b (design B2) - the persisted state of the graph ({@code gdrive_import_sections}) as seen by
 * the coordinator and the section tasks. Every write is conditional on the current section status, so a
 * cancel or the sweep that ended the section first is never overwritten.
 */
public interface GdriveImportSectionStore {

    /**
     * @param roleCode role of the job's user, for the security context copied into the tasks
     */
    record JobInfo(Long jobId, Long projectId, Long userId, String roleCode, String fileId,
                   boolean cancelRequested, GdriveImportMode mode, List<String> targetSections) {

        /** FOR-05-04c: normalizes a missing mode to {@code INITIAL_IMPORT}; {@code null} targets mean all. */
        public JobInfo {
            mode = mode == null ? GdriveImportMode.INITIAL_IMPORT : mode;
            targetSections = targetSections == null || targetSections.isEmpty() ? null : targetSections;
        }

        /** An initial import over all sections (pre FOR-05-04c shape). */
        public JobInfo(Long jobId, Long projectId, Long userId, String roleCode, String fileId,
                       boolean cancelRequested) {
            this(jobId, projectId, userId, roleCode, fileId, cancelRequested, GdriveImportMode.INITIAL_IMPORT,
                    null);
        }
    }

    record SectionState(String code, GdriveImportSectionStatus status) {
    }

    /** The job, or {@code null} when it is gone. */
    JobInfo job(Long jobId);

    boolean isCancelRequested(Long jobId);

    /** {@code QUEUED} to {@code RUNNING}; no-op when the job is already running or ended. */
    void markJobRunning(Long jobId);

    List<SectionState> sections(Long jobId);

    /** {@code WAITING} to {@code SKIPPED} with {@code failureCode}; {@code true} when it was waiting. */
    boolean skip(Long jobId, String code, String failureCode);

    /** {@code WAITING} to {@code RUNNING}, stage {@code PARSING}; {@code true} when it was waiting. */
    boolean start(Long jobId, String code);

    void stage(Long jobId, String code, GdriveImportSectionStage stage);

    void counters(Long jobId, String code, SectionProgress.Snapshot snapshot);

    /**
     * FOR-05-04c: stores the script version that produced the parse, the attempts tried and the version
     * generated during the run on a running section. Default no-op so other stores need not implement it.
     */
    default void scriptVersion(Long jobId, String code, Long versionId, Integer attemptsTried,
                               Long generatedVersionId) {
    }

    /**
     * FOR-05-04c (Requirement 24.2): {@code RUNNING} to {@code AWAITING_DECISION}; {@code true} when the section
     * was running. Default {@code false} so other stores need not implement it.
     */
    default boolean awaitDecision(Long jobId, String code) {
        return false;
    }

    /**
     * FOR-05-04c: a section that paused although its decision was answered meanwhile goes back to
     * {@code WAITING} and the job to {@code RUNNING}, so the coordinator runs it again.
     */
    default boolean resumeDecision(Long jobId, String code) {
        return false;
    }

    /** Ends a running section; the stage mirrors {@code status}; stores the report part. */
    void finish(Long jobId, String code, GdriveImportSectionStatus status, String failureCode,
                String parseMethod, ImportReport report);
}
