package com.foremen.service.procurement.summary;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.PurchaseRequestEntity;
import com.foremen.service.PurchaseRequestService;
import com.foremen.service.procurement.access.ProcurementProjectAccess;
import com.foremen.service.procurement.externalorder.ExternalOrderStatus;

import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;

/**
 * FOR-11-07b (R4.4, R21.4): totals of {@code GET /api/purchase-requests/summary} over the same specification as
 * the request list ({@link PurchaseRequestService#buildFinalSpecification}: query, hideDelivered, project
 * scope). Request ids come from the specification; sums are SQL aggregates over their non-cancelled positions
 * with per-line rounding like {@code PurchaseRequestListAssembler} ({@code round2(price x qty)}).
 *
 * <p>{@code positionsWithoutSupply}: non-cancelled positions without a line on a non-cancelled external order
 * (the list's {@code toPurchaseCount}, summed). Money fields are {@code null} unless the caller is ADMIN,
 * MANAGER or BUYER.
 */
@Service
public class PurchaseRequestSummaryService {

    static final int CHUNK = 1000;

    public record Summary(long count, BigDecimal plannedPurchaseNet, BigDecimal saleNet, BigDecimal marginPct,
                          long positionsWithoutSupply) {
    }

    private final EntityManager entityManager;
    private final PurchaseRequestService requestService;
    private final ProcurementProjectAccess access;

    public PurchaseRequestSummaryService(EntityManager entityManager, PurchaseRequestService requestService,
                                         ProcurementProjectAccess access) {
        this.entityManager = entityManager;
        this.requestService = requestService;
        this.access = access;
    }

    @Transactional(readOnly = true)
    public Summary summary(String query, Authentication auth) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<Long> idQuery = cb.createQuery(Long.class);
        Root<PurchaseRequestEntity> root = idQuery.from(PurchaseRequestEntity.class);
        Predicate where = requestService.buildFinalSpecification(query).toPredicate(root, idQuery, cb);
        idQuery.select(root.<Long>get("id")).distinct(true);
        if (where != null) {
            idQuery.where(where);
        }
        List<Long> ids = entityManager.createQuery(idQuery).getResultList();
        boolean money = access.isMoneyPrivileged(auth);
        BigDecimal sale = BigDecimal.ZERO.setScale(2);
        BigDecimal purchase = BigDecimal.ZERO.setScale(2);
        long withoutSupply = 0L;
        for (int from = 0; from < ids.size(); from += CHUNK) {
            List<Long> chunk = ids.subList(from, Math.min(ids.size(), from + CHUNK));
            if (money) {
                Object[] row = entityManager.createQuery(
                        "select coalesce(sum(round(p.salePrice * p.quantity, 2)), 0), "
                                + "coalesce(sum(round(p.plannedPurchasePrice * p.quantity, 2)), 0) "
                                + "from PurchasePositionEntity p where p.status <> :cancelled "
                                + "and p.purchaseRequest.id in :ids", Object[].class)
                        .setParameter("cancelled", PositionStatus.CANCELLED)
                        .setParameter("ids", chunk).getSingleResult();
                sale = sale.add((BigDecimal) row[0]);
                purchase = purchase.add((BigDecimal) row[1]);
            }
            withoutSupply += entityManager.createQuery(
                    "select count(p) from PurchasePositionEntity p where p.status <> :cancelled "
                            + "and p.purchaseRequest.id in :ids and not exists (select 1 from "
                            + "ExternalOrderLineEntity l where l.position = p "
                            + "and l.externalOrder.status <> :orderCancelled)", Long.class)
                    .setParameter("cancelled", PositionStatus.CANCELLED)
                    .setParameter("orderCancelled", ExternalOrderStatus.CANCELLED)
                    .setParameter("ids", chunk).getSingleResult();
        }
        if (!money) {
            return new Summary(ids.size(), null, null, null, withoutSupply);
        }
        BigDecimal margin = sale.signum() == 0 ? null
                : sale.subtract(purchase).multiply(BigDecimal.valueOf(100)).divide(sale, 2, RoundingMode.HALF_UP);
        return new Summary(ids.size(), purchase.setScale(2, RoundingMode.HALF_UP),
                sale.setScale(2, RoundingMode.HALF_UP), margin, withoutSupply);
    }
}
