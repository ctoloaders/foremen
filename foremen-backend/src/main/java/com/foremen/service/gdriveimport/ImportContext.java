package com.foremen.service.gdriveimport;

/**
 * FOR-05-04b (Requirement 3.3, design B2/D10) — explicit marker that a write is performed by the import
 * job {@code jobId} itself for {@code projectId}, so {@link GdriveImportLockGuard} lets it through.
 *
 * <p>The same marker is the import mode of design D5/F2: while the thread is inside the scope opened by
 * {@link GdriveImportLockGuard#bypass(ImportContext)}, {@link #active(Long)} is {@code true} and the few
 * gates that cannot be replayed for already-agreed data (client send and approval, readiness gate, estimate
 * sync after activation) accept the import's own call. Every such gate checks it, so normal flows are
 * unchanged.
 *
 * @param jobId     the active import job
 * @param projectId the project the job owns
 */
public record ImportContext(Long jobId, Long projectId) {

    /** {@code true} while the calling thread runs the import's own writes for {@code projectId}. */
    public static boolean active(Long projectId) {
        return GdriveImportLockGuard.inImportScope(projectId);
    }
}
