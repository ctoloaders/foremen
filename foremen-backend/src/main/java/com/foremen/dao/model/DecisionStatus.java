package com.foremen.dao.model;

/**
 * FOR-05-04c (Requirements 24.2, 24.7, 25.3; design G2) — lifecycle of a Google Drive import decision.
 * {@link #PENDING} waits for a user (at most one per job and code); {@link #RESOLVED} carries the chosen
 * candidate; {@link #EXPIRED} ends a decision of a cancelled or timed-out job.
 */
public enum DecisionStatus {
    PENDING,
    RESOLVED,
    EXPIRED
}
