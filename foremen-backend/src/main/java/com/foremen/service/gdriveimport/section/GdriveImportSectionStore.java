package com.foremen.service.gdriveimport.section;

import java.util.List;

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
                   boolean cancelRequested) {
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

    /** Ends a running section; the stage mirrors {@code status}; stores the report part. */
    void finish(Long jobId, String code, GdriveImportSectionStatus status, String failureCode,
                String parseMethod, ImportReport report);
}
