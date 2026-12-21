package com.foremen.service.procurement.approval;

/** FOR-05-15 R6.5: the client added an AI-found material as an approved position. */
public record ClientMaterialAddedEvent(Long projectId, Long positionId, String material) {}
