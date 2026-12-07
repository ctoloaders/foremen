package com.foremen.service.procurement.summary;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.dao.model.ExternalOrderEntity;
import com.foremen.dao.model.ShipmentStatus;
import com.foremen.service.procurement.externalorder.ExternalOrderService;
import com.foremen.service.procurement.externalorder.ExternalOrderStatus;

import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;

/**
 * FOR-11-07b (R4.5, R21.4): totals of {@code GET /api/external-orders/summary} over the specification of the
 * external-order list ({@link ExternalOrderService#buildFinalSpecification}: query, project scope) plus the
 * optional {@code status} parameter.
 *
 * <p>{@code count} counts every matching order. The money sums and {@code paidWithoutDelivery} skip CANCELLED
 * orders: {@code purchaseNet = sum(round2(unitPurchaseNet x qty))} of the order lines, {@code deliveryNet =
 * sum(deliveryCostNet)}, {@code saleNet = sum(round2(position salePrice x line qty))}, {@code
 * paidWithoutDelivery}: PAID orders none of whose positions is on a non-cancelled shipment. The caller's money
 * audience (ADMIN, MANAGER, BUYER, FINANCIER) is checked by the controller.
 */
@Service
public class ExternalOrderSummaryService {

    public record Summary(long count, BigDecimal purchaseNet, BigDecimal deliveryNet, BigDecimal saleNet,
                          long paidWithoutDelivery) {
    }

    private final EntityManager entityManager;
    private final ExternalOrderService orderService;

    public ExternalOrderSummaryService(EntityManager entityManager, ExternalOrderService orderService) {
        this.entityManager = entityManager;
        this.orderService = orderService;
    }

    @Transactional(readOnly = true)
    public Summary summary(String query, ExternalOrderStatus status) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<Long> idQuery = cb.createQuery(Long.class);
        Root<ExternalOrderEntity> root = idQuery.from(ExternalOrderEntity.class);
        Predicate where = orderService.buildFinalSpecification(query).toPredicate(root, idQuery, cb);
        if (status != null) {
            Predicate byStatus = cb.equal(root.get("status"), status);
            where = where == null ? byStatus : cb.and(where, byStatus);
        }
        idQuery.select(root.<Long>get("id")).distinct(true);
        if (where != null) {
            idQuery.where(where);
        }
        List<Long> ids = entityManager.createQuery(idQuery).getResultList();
        BigDecimal purchase = BigDecimal.ZERO.setScale(2);
        BigDecimal delivery = BigDecimal.ZERO.setScale(2);
        BigDecimal sale = BigDecimal.ZERO.setScale(2);
        long paidWithoutDelivery = 0L;
        int chunkSize = PurchaseRequestSummaryService.CHUNK;
        for (int from = 0; from < ids.size(); from += chunkSize) {
            List<Long> chunk = ids.subList(from, Math.min(ids.size(), from + chunkSize));
            Object[] lines = entityManager.createQuery(
                    "select coalesce(sum(round(l.unitPurchaseNet * l.quantity, 2)), 0), "
                            + "coalesce(sum(round(p.salePrice * l.quantity, 2)), 0) "
                            + "from ExternalOrderLineEntity l join l.position p where l.externalOrder.id in :ids "
                            + "and l.externalOrder.status <> :cancelled", Object[].class)
                    .setParameter("cancelled", ExternalOrderStatus.CANCELLED)
                    .setParameter("ids", chunk).getSingleResult();
            purchase = purchase.add((BigDecimal) lines[0]);
            sale = sale.add((BigDecimal) lines[1]);
            delivery = delivery.add(entityManager.createQuery(
                    "select coalesce(sum(o.deliveryCostNet), 0) from ExternalOrderEntity o "
                            + "where o.id in :ids and o.status <> :cancelled", BigDecimal.class)
                    .setParameter("cancelled", ExternalOrderStatus.CANCELLED)
                    .setParameter("ids", chunk).getSingleResult());
            paidWithoutDelivery += entityManager.createQuery(
                    "select count(o) from ExternalOrderEntity o where o.id in :ids and o.status = :paid "
                            + "and not exists (select 1 from ShipmentLineEntity s where "
                            + "s.shipment.status <> :shipmentCancelled and exists (select 1 from "
                            + "ExternalOrderLineEntity l where l.externalOrder = o and l.position = s.position))",
                    Long.class)
                    .setParameter("paid", ExternalOrderStatus.PAID)
                    .setParameter("shipmentCancelled", ShipmentStatus.CANCELLED)
                    .setParameter("ids", chunk).getSingleResult();
        }
        return new Summary(ids.size(), purchase, delivery, sale, paidWithoutDelivery);
    }
}
