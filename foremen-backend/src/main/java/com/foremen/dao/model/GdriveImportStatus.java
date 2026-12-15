package com.foremen.dao.model;

import java.util.List;

/**
 * FOR-05-04b (Requirement 3.2) — lifecycle of a Google Drive import job. {@link #QUEUED} and
 * {@link #RUNNING} are active (one active job per project, partial unique index of changeset 412);
 * the others are terminal.
 */
public enum GdriveImportStatus {
    QUEUED,
    RUNNING,
    /** FOR-05-04c (design G1): paused until a user resolves a decision; non-terminal. */
    AWAITING_DECISION,
    COMPLETED,
    COMPLETED_WITH_WARNINGS,
    FAILED,
    CANCELLED;

    /** The non-terminal statuses, for {@code IN} guards in DAO queries. */
    public static final List<GdriveImportStatus> ACTIVE = List.of(QUEUED, RUNNING, AWAITING_DECISION);

    /**
     * FOR-05-04c (design G1): the jobs a worker drives ({@link #QUEUED}, {@link #RUNNING}); a paused
     * {@link #AWAITING_DECISION} job is excluded, so the stale sweep and the startup recovery leave it alone.
     */
    public static final List<GdriveImportStatus> IN_PROCESS = List.of(QUEUED, RUNNING);

    /** The terminal statuses, for {@code NOT IN} guards in DAO queries. */
    public static final List<GdriveImportStatus> TERMINAL =
            List.of(COMPLETED, COMPLETED_WITH_WARNINGS, FAILED, CANCELLED);

    /** @return {@code true} for every status outside {@link #ACTIVE} */
    public boolean isTerminal() {
        return !ACTIVE.contains(this);
    }
}
