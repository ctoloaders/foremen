package com.foremen.service.gdriveimport;

/**
 * FOR-05-04b (design B1/B2) — dispatch hook called by {@link GdriveImportService#start} after the
 * project, job and section rows are committed. The coordinator of task 4.1a implements it (downloads the
 * workbook and submits section tasks on {@code gdriveImportTaskExecutor}). Without an implementation the
 * job stays {@code QUEUED}.
 */
public interface GdriveImportDispatcher {

    /** Starts the asynchronous part of the job; must return quickly and must not throw. */
    void dispatch(Long jobId);
}
