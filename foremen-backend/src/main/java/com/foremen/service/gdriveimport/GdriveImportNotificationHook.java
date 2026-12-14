package com.foremen.service.gdriveimport;

import com.foremen.dao.model.GdriveImportStatus;

/**
 * FOR-05-04b (design B12) — narrow hook the terminator calls after the terminal update commits. The
 * notification emitter of task 4.12 implements it; until then nothing is sent. Implementations must be
 * best effort and must not send anything for {@link GdriveImportStatus#CANCELLED}.
 */
public interface GdriveImportNotificationHook {

    /**
     * @param jobId       the finished job
     * @param projectId   its project
     * @param creatorId   the user who started the import (the recipient)
     * @param status      the terminal status
     * @param failureCode the failure code of a failed job, otherwise {@code null}
     */
    void onFinished(Long jobId, Long projectId, Long creatorId, GdriveImportStatus status, String failureCode);
}
