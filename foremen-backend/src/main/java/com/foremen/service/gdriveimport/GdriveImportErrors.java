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
    /** Failure code: the job waited longer than {@code decision-timeout} for a decision. */
    public static final String DECISION_TIMEOUT = "error.gdriveImport.decisionTimeout";
    /** 400 when the submitted choice is not a candidate code of the decision (FOR-05-04c, Requirement 25.2). */
    public static final String DECISION_CHOICE_INVALID = "error.gdriveImport.decisionChoiceInvalid";
    /** 409 when the decision is not {@code PENDING} or not of the project's active job. */
    public static final String DECISION_NOT_PENDING = "error.gdriveImport.decisionNotPending";
    /** 404 for an unknown decision id. */
    public static final String DECISION_NOT_FOUND = "error.gdriveImport.decisionNotFound";
    /** Section code: the section was skipped because the job ended before it started. */
    public static final String SKIPPED_JOB_ENDED = "jobEnded";
    /** Section code prefix: a dependency failed, e.g. {@code dependencyFailed:ROOMS}. */
    public static final String DEPENDENCY_FAILED = "dependencyFailed:";

    private GdriveImportErrors() {
    }
}
