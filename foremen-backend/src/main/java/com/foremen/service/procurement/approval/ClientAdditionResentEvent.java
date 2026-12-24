package com.foremen.service.procurement.approval;

/** FOR-11-02 Round 7: the client sent a declined position to the manager again. */
public record ClientAdditionResentEvent(Long projectId, Long positionId, Long actorUserId) {
}
