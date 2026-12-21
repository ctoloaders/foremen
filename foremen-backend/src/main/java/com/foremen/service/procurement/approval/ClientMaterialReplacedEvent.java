package com.foremen.service.procurement.approval;

/** FOR-05-15 R6.4: the client replaced a material; {@code targetKind} is {@code POSITION} or {@code LINE}. */
public record ClientMaterialReplacedEvent(Long projectId, Long targetId, String targetKind, String oldMaterial,
                                          String newMaterial) {}
