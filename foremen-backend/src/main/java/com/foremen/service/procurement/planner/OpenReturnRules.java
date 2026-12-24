package com.foremen.service.procurement.planner;

import java.util.List;
import java.util.UUID;

import com.foremen.dao.model.GoodsReceiptEntity;
import com.foremen.dao.model.PurchasePositionEntity;
import com.foremen.dao.model.ReceiptKind;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;

/**
 * FOR-11-05 Round 6 #10: a position has an <em>open return / complaint</em> while a live (not voided) receipt event
 * of kind {@code RETURNED} or {@code MISSING} has no later {@code ACCEPTED} event. Rows of one receipt batch share a
 * {@code clientRequestId}; an {@code ACCEPTED} row of the same batch does not resolve the complaint recorded with it.
 * Derived from the receipts, so there is no stored flag and no new position status.
 */
public final class OpenReturnRules {
    private OpenReturnRules() {
    }

    /** One live receipt row of a position. */
    public record Row(long id, ReceiptKind kind, UUID clientRequestId) {
    }

    /** In-memory rule over the live receipt rows of one position (ascending id). */
    public static boolean isOpen(List<Row> rows) {
        for (Row r : rows) {
            if (r.kind() == ReceiptKind.ACCEPTED) {
                continue;
            }
            boolean resolved = rows.stream().anyMatch(a -> a.kind() == ReceiptKind.ACCEPTED && a.id() > r.id()
                    && (a.clientRequestId() == null || r.clientRequestId() == null
                            || !a.clientRequestId().equals(r.clientRequestId())));
            if (!resolved) {
                return true;
            }
        }
        return false;
    }

    /** The same rule as a predicate on a position root (counts of the board and the planner). */
    public static Predicate predicate(Root<PurchasePositionEntity> root, CriteriaQuery<?> query,
                                      CriteriaBuilder cb) {
        Subquery<Long> sub = query.subquery(Long.class);
        Root<GoodsReceiptEntity> r = sub.from(GoodsReceiptEntity.class);
        Subquery<Long> later = sub.subquery(Long.class);
        Root<GoodsReceiptEntity> a = later.from(GoodsReceiptEntity.class);
        later.select(a.<Long>get("id")).where(
                cb.equal(a.get("position"), root),
                cb.equal(a.get("kind"), ReceiptKind.ACCEPTED),
                cb.isNull(a.get("voidedAt")),
                cb.greaterThan(a.<Long>get("id"), r.<Long>get("id")),
                cb.or(cb.isNull(a.get("clientRequestId")), cb.isNull(r.get("clientRequestId")),
                        cb.notEqual(a.get("clientRequestId"), r.get("clientRequestId"))));
        sub.select(r.<Long>get("id")).where(
                cb.equal(r.get("position"), root),
                r.get("kind").in(ReceiptKind.RETURNED, ReceiptKind.MISSING),
                cb.isNull(r.get("voidedAt")),
                cb.not(cb.exists(later)));
        return cb.exists(sub);
    }
}
