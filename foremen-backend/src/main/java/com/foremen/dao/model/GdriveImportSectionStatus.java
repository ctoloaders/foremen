package com.foremen.dao.model;

/**
 * FOR-05-04b (Requirement 21) — status of one section process of a Google Drive import job.
 * {@link #WAITING} and {@link #RUNNING} are active; every other value is terminal.
 */
public enum GdriveImportSectionStatus {
    WAITING,
    RUNNING,
    /** FOR-05-04c (design G1): paused for a user decision; non-terminal. */
    AWAITING_DECISION,
    COMPLETED,
    COMPLETED_WITH_WARNINGS,
    FAILED,
    /** A dependency failed or the job was cancelled before the section started. */
    SKIPPED,
    CANCELLED;

    /** @return {@code true} once the section can no longer change */
    public boolean isTerminal() {
        return this != WAITING && this != RUNNING && this != AWAITING_DECISION;
    }
}
