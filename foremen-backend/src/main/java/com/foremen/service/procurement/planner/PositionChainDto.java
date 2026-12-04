package com.foremen.service.procurement.planner;

/**
 * FOR-11-07 (R13.4): where a position stands in the delivery chain, the latest live document of each type.
 * Identifiers, numbers and statuses only: no money field, and never referenced from a CLIENT DTO.
 * {@code externalOrderNumber} is the supplier's reference number, {@code shipmentNumber} the tracking number
 * (a shipment has no number of its own); either may be {@code null}.
 */
public record PositionChainDto(Long proformaId, String proformaNumber, String proformaStatus,
                               Long requestId, String requestNumber,
                               Long externalOrderId, String externalOrderNumber, String externalOrderStatus,
                               Long shipmentId, String shipmentNumber, String shipmentStatus,
                               String approvalRoundKind) {
}
