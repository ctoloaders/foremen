package com.foremen.service.gdriveimport;

/** FOR-05-04b — message and failure codes of the import job (design B6). */
public final class GdriveImportErrors {

    /** 409 while the project is locked by a running import. */
    public static final String LOCKED = "error.gdriveImport.locked";
    /** 409 when the project already has a non-terminal job. */
    public static final String ALREADY_RUNNING = "error.gdriveImport.alreadyRunning";
    /** 404 when the project has no import job. */
    public static final String NOT_FOUND = "error.gdriveImport.notFound";
    /** 409 when cancelling a terminal job. */
    public static final String NOT_ACTIVE = "error.gdriveImport.notActive";
    /** Failure code: the process died or restarted while the job ran. */
    public static final String INTERRUPTED = "error.gdriveImport.interrupted";
    /** Failure code: the job stayed non-terminal longer than {@code job-timeout}. */
    public static final String TIMEOUT = "error.gdriveImport.timeout";
    /** Section code: the section was skipped because the job ended before it started. */
    public static final String SKIPPED_JOB_ENDED = "jobEnded";
    /** Section code prefix: a dependency failed, e.g. {@code dependencyFailed:ROOMS}. */
    public static final String DEPENDENCY_FAILED = "dependencyFailed:";

    private GdriveImportErrors() {
    }
}
