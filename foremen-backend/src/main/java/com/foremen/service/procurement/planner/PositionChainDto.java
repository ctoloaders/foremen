package com.foremen.service.procurement.planner;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
/**
 * FOR-11-07 (R13.4): where a position stands in the delivery chain, the latest live document of each type.
 * Identifiers, numbers and statuses only: no money field, and never referenced from a CLIENT DTO.
 * {@code externalOrderNumber} is the supplier's reference number, {@code shipmentNumber} the tracking number
 * (a shipment has no number of its own); either may be {@code null}.
 * FOR-11-07b (R5.3, R21.3) per-stage columns, all nullable: {@code approvalSentAt} creation time of the open
 * approval round; {@code proformaDueDate} due date of the proforma's payment; {@code shipmentCarrier} carrier code
 * of the latest live shipment; {@code shipmentEtaDate}/{@code shipmentEtaFrom}/{@code shipmentEtaTo} its ETA day and
 * time window; {@code deliveredAt} time of the first ACCEPTED, not voided receipt (else the shipment's delivered
 * time); {@code receivedByName} name of that receipt's author.
 * FOR-11-05 Round 6 #10: {@code openReturn} is true while a RETURNED / MISSING receipt of the position has no later
 * ACCEPTED one ({@link OpenReturnRules}); the board puts such a position in its "Return / complaint" column.
 */
public record PositionChainDto(Long proformaId, String proformaNumber, String proformaStatus,
                               Long requestId, String requestNumber,
                               Long externalOrderId, String externalOrderNumber, String externalOrderStatus,
                               Long shipmentId, String shipmentNumber, String shipmentStatus,
                               String approvalRoundKind,
                               LocalDateTime approvalSentAt, LocalDate proformaDueDate,
                               String shipmentCarrier, LocalDate shipmentEtaDate,
                               LocalTime shipmentEtaFrom, LocalTime shipmentEtaTo,
                               OffsetDateTime deliveredAt, String receivedByName,
                               boolean openReturn) {
}
