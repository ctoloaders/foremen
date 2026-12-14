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
    COMPLETED,
    COMPLETED_WITH_WARNINGS,
    FAILED,
    CANCELLED;

    /** The non-terminal statuses, for {@code IN} guards in DAO queries. */
    public static final List<GdriveImportStatus> ACTIVE = List.of(QUEUED, RUNNING);

    /** The terminal statuses, for {@code NOT IN} guards in DAO queries. */
    public static final List<GdriveImportStatus> TERMINAL =
            List.of(COMPLETED, COMPLETED_WITH_WARNINGS, FAILED, CANCELLED);

    /** @return {@code true} for every status except {@link #QUEUED} and {@link #RUNNING} */
    public boolean isTerminal() {
        return this != QUEUED && this != RUNNING;
    }
}
