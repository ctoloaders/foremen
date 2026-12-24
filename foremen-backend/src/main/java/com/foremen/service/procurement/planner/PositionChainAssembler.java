package com.foremen.service.procurement.planner;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.dao.model.ReceiptKind;
import com.foremen.dao.model.ShipmentStatus;
import com.foremen.service.procurement.approval.ApprovalRoundStatus;
import com.foremen.service.procurement.externalorder.ExternalOrderStatus;

import jakarta.persistence.EntityManager;

/**
 * FOR-11-07 (R13.4): resolves the {@link PositionChainDto} of every position of a page with one query per
 * relation (proforma lines, request, external order lines, shipment lines, open approval rounds), so the
 * statement count does not grow with the page size. For each document type the latest live one (highest id)
 * wins: an active proforma line, a non-cancelled external order, a non-cancelled shipment, an open round.
 */
@Service
public class PositionChainAssembler {

    private final EntityManager entityManager;

    public PositionChainAssembler(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** Chain of each given position id; a position without any document maps to an all-null chain. */
    @Transactional(readOnly = true)
    public Map<Long, PositionChainDto> assemble(Collection<Long> positionIds) {
        Map<Long, PositionChainDto> result = new HashMap<>();
        if (positionIds == null || positionIds.isEmpty()) {
            return result;
        }
        List<Long> ids = List.copyOf(positionIds);

        Map<Long, Object[]> proformas = latest(query(
                "select l.position.id, l.proforma.id, l.proforma.number, l.proforma.payment.status, "
                        + "l.proforma.payment.dueDate "
                        + "from ClientProformaLineEntity l where l.active = true and l.position.id in :ids "
                        + "order by l.proforma.id asc", ids));
        Map<Long, Object[]> requests = latest(query(
                "select p.id, p.purchaseRequest.id, p.purchaseRequest.referenceNumber "
                        + "from PurchasePositionEntity p "
                        + "where p.purchaseRequest is not null and p.id in :ids", ids));
        Map<Long, Object[]> orders = latest(entityManager.createQuery(
                "select l.position.id, l.externalOrder.id, l.externalOrder.referenceNumber, "
                        + "l.externalOrder.status from ExternalOrderLineEntity l "
                        + "where l.externalOrder.status <> :cancelled and l.position.id in :ids "
                        + "order by l.externalOrder.id asc", Object[].class)
                .setParameter("cancelled", ExternalOrderStatus.CANCELLED)
                .setParameter("ids", ids).getResultList());
        Map<Long, Object[]> shipments = latest(entityManager.createQuery(
                "select l.position.id, l.shipment.id, l.shipment.trackingNumber, l.shipment.status, "
                        + "l.shipment.carrierCode, l.shipment.etaDate, l.shipment.etaTimeFrom, "
                        + "l.shipment.etaTimeTo, l.shipment.deliveredAt "
                        + "from ShipmentLineEntity l "
                        + "where l.shipment.status <> :cancelled and l.position.id in :ids "
                        + "order by l.shipment.id asc", Object[].class)
                .setParameter("cancelled", ShipmentStatus.CANCELLED)
                .setParameter("ids", ids).getResultList());
        Map<Long, Object[]> rounds = latest(entityManager.createQuery(
                "select r.position.id, r.kind, r.createdDate from PositionApprovalRoundEntity r "
                        + "where r.status = :open and r.position.id in :ids order by r.id asc", Object[].class)
                .setParameter("open", ApprovalRoundStatus.OPEN)
                .setParameter("ids", ids).getResultList());

        // One statement for the live receipts: the first ACCEPTED one gives deliveredAt / receivedByName, all of them
        // give the open return flag (FOR-11-05 Round 6 #10).
        List<Object[]> receiptRows = entityManager.createQuery(
                "select g.position.id, g.occurredAt, u.name, g.kind, g.id, g.clientRequestId "
                        + "from GoodsReceiptEntity g left join g.receivedBy u "
                        + "where g.voidedAt is null and g.position.id in :ids "
                        + "order by g.occurredAt desc, g.id desc", Object[].class)
                .setParameter("ids", ids).getResultList();
        Map<Long, Object[]> receipts = new HashMap<>();
        Map<Long, List<OpenReturnRules.Row>> liveRows = new HashMap<>();
        for (Object[] row : receiptRows) {
            Long positionId = (Long) row[0];
            if (row[3] == ReceiptKind.ACCEPTED) {
                receipts.put(positionId, row); // rows come latest first: the last ACCEPTED one is the first
            }
            liveRows.computeIfAbsent(positionId, k -> new java.util.ArrayList<>()).add(
                    new OpenReturnRules.Row((Long) row[4], (ReceiptKind) row[3], (java.util.UUID) row[5]));
        }
        liveRows.values().forEach(rows -> rows.sort(java.util.Comparator.comparingLong(OpenReturnRules.Row::id)));
        for (Long id : ids) {
            Object[] receipt = receipts.get(id);
            Object[] proforma = proformas.get(id);
            Object[] request = requests.get(id);
            Object[] order = orders.get(id);
            Object[] shipment = shipments.get(id);
            Object[] round = rounds.get(id);
            result.put(id, new PositionChainDto(
                    proforma == null ? null : (Long) proforma[1],
                    proforma == null ? null : (String) proforma[2],
                    proforma == null ? null : String.valueOf(proforma[3]),
                    request == null ? null : (Long) request[1],
                    request == null ? null : (String) request[2],
                    order == null ? null : (Long) order[1],
                    order == null ? null : (String) order[2],
                    order == null ? null : String.valueOf(order[3]),
                    shipment == null ? null : (Long) shipment[1],
                    shipment == null ? null : (String) shipment[2],
                    shipment == null ? null : String.valueOf(shipment[3]),
                    round == null ? null : String.valueOf(round[1]),
                    round == null ? null : (LocalDateTime) round[2],
                    proforma == null ? null : (LocalDate) proforma[4],
                    shipment == null ? null : (String) shipment[4],
                    shipment == null ? null : (LocalDate) shipment[5],
                    shipment == null ? null : (LocalTime) shipment[6],
                    shipment == null ? null : (LocalTime) shipment[7],
                    receipt != null ? (OffsetDateTime) receipt[1]
                            : shipment == null ? null : (OffsetDateTime) shipment[8],
                    receipt == null ? null : (String) receipt[2],
                    OpenReturnRules.isOpen(liveRows.getOrDefault(id, List.of()))));
        }
        return result;
    }

    private List<Object[]> query(String jpql, List<Long> ids) {
        return entityManager.createQuery(jpql, Object[].class).setParameter("ids", ids).getResultList();
    }

    /** Keeps the last row per position; the queries are ordered by document id ascending. */
    private static Map<Long, Object[]> latest(List<Object[]> rows) {
        Map<Long, Object[]> byPosition = new HashMap<>();
        for (Object[] row : rows) {
            byPosition.put((Long) row[0], row);
        }
        return byPosition;
    }
}
