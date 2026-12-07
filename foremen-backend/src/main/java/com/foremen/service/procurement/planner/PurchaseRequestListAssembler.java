package com.foremen.service.procurement.planner;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.dao.model.PositionStatus;
import com.foremen.service.model.PurchaseRequestServiceModel;
import com.foremen.service.procurement.access.ProcurementProjectAccess;
import com.foremen.service.procurement.externalorder.ExternalOrderStatus;
import com.foremen.service.procurement.proforma.ProformaStatus;

import jakarta.persistence.EntityManager;

/**
 * FOR-11-07b (R8.1, R21.1): fills the request list columns {@code proformaId}, {@code proformaNumber},
 * {@code managerName}, {@code toPurchaseCount} and, for money-privileged callers, the five money sums.
 *
 * <p>One query per relation for the whole page (proforma lines, request creators, positions, live external
 * order lines, creator users), so the statement count does not depend on the page size (same shape as
 * {@link PositionChainAssembler}).
 *
 * <p>Definitions:
 * <ul>
 *   <li>proforma: the latest (highest id) non-cancelled proforma that holds an active line of a position of
 *       the request;</li>
 *   <li>managerName: the creator of the request (audit {@code createdBy}, a user id or an e-mail), resolved
 *       to the user's name; {@code null} when it cannot be resolved (for example {@code system});</li>
 *   <li>toPurchaseCount: non-cancelled positions of the request without a line on a non-cancelled external
 *       order;</li>
 *   <li>money (non-cancelled positions only): {@code saleNet = saleLimitNet = sum(round2(salePrice x qty))},
 *       {@code saleVat} with the sale VAT rate, {@code plannedPurchaseNet = sum(round2(plannedPurchasePrice x
 *       qty))}, {@code purchaseVat} with the purchase VAT rate; rounding per line like
 *       {@link PositionMoneyMath}. A position with no price contributes zero.</li>
 * </ul>
 */
@Service
public class PurchaseRequestListAssembler {

    private final EntityManager entityManager;
    private final ProcurementProjectAccess access;

    public PurchaseRequestListAssembler(EntityManager entityManager, ProcurementProjectAccess access) {
        this.entityManager = entityManager;
        this.access = access;
    }

    /** Enriches the models in place; {@code null} elements are skipped. Money only for ADMIN, MANAGER, BUYER. */
    @Transactional(readOnly = true)
    public void enrich(Collection<? extends PurchaseRequestServiceModel> models) {
        if (models == null) {
            return;
        }
        List<PurchaseRequestServiceModel> targets = models.stream()
                .filter(m -> m != null && m.getId() != null).map(m -> (PurchaseRequestServiceModel) m).toList();
        if (targets.isEmpty()) {
            return;
        }
        boolean money = access.isMoneyPrivileged(SecurityContextHolder.getContext().getAuthentication());
        List<Long> ids = targets.stream().map(PurchaseRequestServiceModel::getId).distinct().toList();

        Map<Long, Object[]> proformas = new HashMap<>();
        for (Object[] row : entityManager.createQuery(
                "select l.position.purchaseRequest.id, l.proforma.id, l.proforma.number "
                        + "from ClientProformaLineEntity l "
                        + "where l.active = true and l.proforma.payment.status <> :cancelled "
                        + "and l.position.purchaseRequest.id in :ids order by l.proforma.id asc", Object[].class)
                .setParameter("cancelled", ProformaStatus.CANCELLED.name())
                .setParameter("ids", ids).getResultList()) {
            proformas.put((Long) row[0], row);
        }

        Map<Long, String> creators = new HashMap<>();
        for (Object[] row : entityManager.createQuery(
                "select r.id, r.createdBy from PurchaseRequestEntity r where r.id in :ids", Object[].class)
                .setParameter("ids", ids).getResultList()) {
            if (row[1] != null) {
                creators.put((Long) row[0], ((String) row[1]).trim());
            }
        }
        Map<String, String> names = userNames(creators.values());

        Set<Long> withLiveLine = new HashSet<>(entityManager.createQuery(
                "select distinct l.position.id from ExternalOrderLineEntity l "
                        + "where l.externalOrder.status <> :cancelled and l.position.purchaseRequest.id in :ids",
                Long.class)
                .setParameter("cancelled", ExternalOrderStatus.CANCELLED)
                .setParameter("ids", ids).getResultList());

        Map<Long, Totals> totals = new HashMap<>();
        for (Object[] row : entityManager.createQuery(
                "select p.purchaseRequest.id, p.id, p.quantity, p.salePrice, sr.rate, p.plannedPurchasePrice, "
                        + "pr.rate from PurchasePositionEntity p left join p.saleVatRate sr "
                        + "left join p.purchaseVatRate pr "
                        + "where p.status <> :cancelled and p.purchaseRequest.id in :ids", Object[].class)
                .setParameter("cancelled", PositionStatus.CANCELLED)
                .setParameter("ids", ids).getResultList()) {
            totals.computeIfAbsent((Long) row[0], k -> new Totals()).add(row, withLiveLine.contains((Long) row[1]));
        }

        for (PurchaseRequestServiceModel m : targets) {
            Object[] proforma = proformas.get(m.getId());
            m.setProformaId(proforma == null ? null : (Long) proforma[1]);
            m.setProformaNumber(proforma == null ? null : (String) proforma[2]);
            String creator = creators.get(m.getId());
            m.setManagerName(creator == null ? null : names.get(key(creator)));
            Totals t = totals.getOrDefault(m.getId(), new Totals());
            m.setToPurchaseCount(t.toPurchase);
            if (money) {
                PositionMoneyMath.Totals sale = PositionMoneyMath.sum(t.saleLines);
                PositionMoneyMath.Totals purchase = PositionMoneyMath.sum(t.purchaseLines);
                m.setSaleNet(sale.net());
                m.setSaleLimitNet(sale.net());
                m.setSaleVat(sale.vat());
                m.setPlannedPurchaseNet(purchase.net());
                m.setPurchaseVat(purchase.vat());
            } else {
                m.setSaleNet(null);
                m.setSaleLimitNet(null);
                m.setSaleVat(null);
                m.setPlannedPurchaseNet(null);
                m.setPurchaseVat(null);
            }
        }
    }

    /** Names of the creators; the map key is {@link #key(String)} of the stored {@code createdBy}. */
    private Map<String, String> userNames(Collection<String> createdBy) {
        Map<String, String> result = new HashMap<>();
        Set<Long> userIds = new LinkedHashSet<>();
        Set<String> emails = new LinkedHashSet<>();
        for (String value : createdBy) {
            if (value.isEmpty()) {
                continue;
            }
            Long id = parseId(value);
            if (id != null) {
                userIds.add(id);
            } else {
                emails.add(value.toLowerCase(Locale.ROOT));
            }
        }
        if (!userIds.isEmpty()) {
            for (Object[] row : entityManager.createQuery(
                    "select u.id, u.name from UserEntity u where u.id in :ids", Object[].class)
                    .setParameter("ids", new ArrayList<>(userIds)).getResultList()) {
                result.put(key(String.valueOf(row[0])), (String) row[1]);
            }
        }
        if (!emails.isEmpty()) {
            for (Object[] row : entityManager.createQuery(
                    "select lower(u.email), u.name from UserEntity u where lower(u.email) in :emails",
                    Object[].class).setParameter("emails", new ArrayList<>(emails)).getResultList()) {
                result.put(key((String) row[0]), (String) row[1]);
            }
        }
        return result;
    }

    private static String key(String createdBy) {
        return createdBy.toLowerCase(Locale.ROOT);
    }

    private static Long parseId(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Running totals of one request. */
    private static final class Totals {
        private int toPurchase;
        private final List<PositionMoneyMath.Line> saleLines = new ArrayList<>();
        private final List<PositionMoneyMath.Line> purchaseLines = new ArrayList<>();

        void add(Object[] row, boolean hasLiveLine) {
            if (!hasLiveLine) {
                toPurchase++;
            }
            BigDecimal quantity = (BigDecimal) row[2];
            saleLines.add(PositionMoneyMath.saleLine((BigDecimal) row[3], quantity, (BigDecimal) row[4]));
            purchaseLines.add(PositionMoneyMath.saleLine((BigDecimal) row[5], quantity, (BigDecimal) row[6]));
        }
    }

}
