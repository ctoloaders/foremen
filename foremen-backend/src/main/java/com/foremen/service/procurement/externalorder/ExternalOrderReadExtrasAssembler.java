package com.foremen.service.procurement.externalorder;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import com.foremen.dao.model.ShipmentStatus;
import com.foremen.service.model.ExternalOrderServiceModel;
import com.foremen.service.procurement.access.ProcurementProjectAccess;
import com.foremen.service.procurement.planner.PositionMoneyMath;
import com.foremen.service.procurement.proforma.ProformaStatus;

import jakarta.persistence.EntityManager;

/**
 * FOR-11-07b (R9, R14.4, R21.2): fills the read-only supplies-tab fields of external-order models with
 * at most three queries per call, whatever the page size: order lines with their position, material seller
 * and request; the latest live shipment per position; the live materials proforma per extra position.
 *
 * <p>Seller change: quick purchase keeps a per-position seller reassignment only as the seller of the
 * order the line lands on (no separate column). A line counts as changed when its position's material
 * seller (planned material, else actual) is set and differs from the order seller. A material without a
 * seller has no baseline, so it is never a change.
 *
 * <p>Shipment: shipments link to positions, not orders. The order's shipment is the highest-id
 * non-cancelled shipment among its positions' shipment lines (the {@code PositionChainAssembler} shape).
 *
 * <p>{@code saleNet} is set only for ADMIN, MANAGER, BUYER and FINANCIER (the controller's money audience).
 */
@Component
public class ExternalOrderReadExtrasAssembler {

    private final EntityManager entityManager;
    private final ProcurementProjectAccess access;

    public ExternalOrderReadExtrasAssembler(EntityManager entityManager, ProcurementProjectAccess access) {
        this.entityManager = entityManager;
        this.access = access;
    }

    /** Sets the extra fields on every model that has an id; other models are left as they are. */
    public void enrich(List<? extends ExternalOrderServiceModel> models) {
        List<Long> orderIds = models.stream().map(ExternalOrderServiceModel::getId)
                .filter(Objects::nonNull).distinct().toList();
        if (orderIds.isEmpty()) {
            return;
        }
        boolean money = moneyAudience();
        List<Object[]> lineRows = entityManager.createQuery(
                "select o.id, p.id, l.quantity, p.salePrice, p.addedByBuyer, ps.id, aseller.id, os.id, "
                        + "r.id, r.referenceNumber "
                        + "from ExternalOrderLineEntity l join l.externalOrder o join l.position p "
                        + "left join o.seller os left join p.plannedMaterial pm left join pm.seller ps "
                        + "left join p.actualMaterial am left join am.seller aseller "
                        + "left join p.purchaseRequest r where o.id in :ids order by l.id", Object[].class)
                .setParameter("ids", orderIds).getResultList();

        Set<Long> positionIds = new HashSet<>();
        Set<Long> extraPositionIds = new HashSet<>();
        for (Object[] row : lineRows) {
            positionIds.add((Long) row[1]);
            if (Boolean.TRUE.equals(row[4])) {
                extraPositionIds.add((Long) row[1]);
            }
        }
        Map<Long, Object[]> shipmentByPosition = latestShipments(positionIds);
        Map<Long, Long> proformaByPosition = liveProformas(extraPositionIds);

        Map<Long, Acc> byOrder = new HashMap<>();
        for (Object[] row : lineRows) {
            Acc acc = byOrder.computeIfAbsent((Long) row[0], k -> new Acc());
            Long positionId = (Long) row[1];
            BigDecimal lineSale = PositionMoneyMath.purchaseNet((BigDecimal) row[3], (BigDecimal) row[2]);
            if (lineSale != null) {
                acc.saleNet = acc.saleNet.add(lineSale);
            }
            if (Boolean.TRUE.equals(row[4])) {
                acc.extras++;
                Long proforma = proformaByPosition.get(positionId);
                if (proforma != null && (acc.extrasProformaId == null || proforma > acc.extrasProformaId)) {
                    acc.extrasProformaId = proforma;
                }
            }
            Long materialSeller = row[5] != null ? (Long) row[5] : (Long) row[6];
            if (materialSeller != null && !materialSeller.equals(row[7])) {
                acc.sellerChange = true;
            }
            if (row[8] != null) {
                acc.requests.putIfAbsent((Long) row[8], (String) row[9]);
            }
            Object[] shipment = shipmentByPosition.get(positionId);
            if (shipment != null && (acc.shipment == null || (Long) shipment[1] > (Long) acc.shipment[1])) {
                acc.shipment = shipment;
            }
        }
        for (ExternalOrderServiceModel m : models) {
            if (m.getId() == null) {
                continue;
            }
            Acc acc = byOrder.getOrDefault(m.getId(), new Acc());
            m.setShipmentId(acc.shipment == null ? null : (Long) acc.shipment[1]);
            m.setShipmentNumber(acc.shipment == null ? null : (String) acc.shipment[2]);
            m.setHasSellerChange(acc.sellerChange);
            m.setRequestIds(new ArrayList<>(acc.requests.keySet()));
            m.setRequestNumbers(new ArrayList<>(acc.requests.values()));
            m.setExtrasCount(acc.extras);
            m.setExtrasProformaId(acc.extrasProformaId);
            m.setSaleNet(money ? acc.saleNet : null);
        }
    }

    private Map<Long, Object[]> latestShipments(Set<Long> positionIds) {
        Map<Long, Object[]> result = new HashMap<>();
        if (positionIds.isEmpty()) {
            return result;
        }
        List<Object[]> rows = entityManager.createQuery(
                "select l.position.id, l.shipment.id, l.shipment.trackingNumber from ShipmentLineEntity l "
                        + "where l.shipment.status <> :cancelled and l.position.id in :ids "
                        + "order by l.shipment.id asc", Object[].class)
                .setParameter("cancelled", ShipmentStatus.CANCELLED)
                .setParameter("ids", positionIds).getResultList();
        for (Object[] row : rows) {
            result.put((Long) row[0], row);
        }
        return result;
    }

    private Map<Long, Long> liveProformas(Set<Long> extraPositionIds) {
        Map<Long, Long> result = new HashMap<>();
        if (extraPositionIds.isEmpty()) {
            return result;
        }
        List<Object[]> rows = entityManager.createQuery(
                "select l.position.id, l.proforma.id from ClientProformaLineEntity l "
                        + "where l.active = true and l.position.id in :ids "
                        + "and l.proforma.payment.status <> :cancelled order by l.proforma.id asc", Object[].class)
                .setParameter("cancelled", ProformaStatus.CANCELLED.name())
                .setParameter("ids", extraPositionIds).getResultList();
        for (Object[] row : rows) {
            result.put((Long) row[0], (Long) row[1]);
        }
        return result;
    }

    private boolean moneyAudience() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return access.isMoneyPrivileged(auth) || access.isOrderPaymentRole(auth);
    }

    private static final class Acc {
        BigDecimal saleNet = BigDecimal.ZERO.setScale(2);
        int extras;
        boolean sellerChange;
        Long extrasProformaId;
        Object[] shipment;
        final Map<Long, String> requests = new LinkedHashMap<>();
    }
}
