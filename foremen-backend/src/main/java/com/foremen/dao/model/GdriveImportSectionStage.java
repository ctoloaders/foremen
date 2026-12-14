package com.foremen.dao.model;

/**
 * FOR-05-04b (Requirement 21.3) — stage of a section process: {@link #WAITING} (dependencies not
 * ended), {@link #PARSING} (script, validators, AI re-parse), {@link #WRITING} (creating records),
 * then the terminal stage that mirrors the section status.
 */
public enum GdriveImportSectionStage {
    WAITING,
    PARSING,
    WRITING,
    COMPLETED,
    COMPLETED_WITH_WARNINGS,
    FAILED,
    SKIPPED,
    CANCELLED
}
