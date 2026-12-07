package com.foremen.service.procurement.summary;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.controller.model.ShipmentFilter;
import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.ShipmentEntity;
import com.foremen.dao.model.ShipmentLineEntity;
import com.foremen.dao.model.ShipmentStatus;
import com.foremen.service.procurement.access.ProcurementProjectAccess;
import com.foremen.service.procurement.shipment.TrackingBackoff;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Selection;
import jakarta.persistence.criteria.Subquery;

/**
 * FOR-11-07b (R4.6, R21.4): counters of {@code GET /api/shipments/summary} over the filter of the shipment list
 * (same parameters, same project scope: ADMIN unrestricted, others the caller's allowed projects). The predicates
 * mirror {@code ShipmentService.specification}.
 *
 * <p>{@code inTransit}: IN_TRANSIT or OUT_FOR_DELIVERY; {@code delayed}: not DELIVERED / CANCELLED with an ETA
 * before today (Europe/Warsaw), the list's {@code delayed=true}; {@code deliveredAwaitingAcceptance}: DELIVERED
 * shipments with a position still IN_DELIVERY or PARTIALLY_RECEIVED; {@code total}: every matching shipment.
 */
@Service
public class ShipmentSummaryService {

    private static final ZoneId WARSAW = ZoneId.of("Europe/Warsaw");

    public record Summary(long inTransit, long delayed, long deliveredAwaitingAcceptance, long total) {
    }

    private final EntityManager entityManager;
    private final ProcurementProjectAccess access;
    private final Clock clock;

    public ShipmentSummaryService(EntityManager entityManager, ProcurementProjectAccess access, Clock clock) {
        this.entityManager = entityManager;
        this.access = access;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Summary summary(ShipmentFilter f, Authentication auth) {
        Set<Long> allowed = allowedProjectIdsOrNull(auth);
        if (allowed != null && allowed.isEmpty()) {
            return new Summary(0, 0, 0, 0);
        }
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<Tuple> query = cb.createTupleQuery();
        Root<ShipmentEntity> root = query.from(ShipmentEntity.class);
        LocalDate today = LocalDate.now(clock.withZone(WARSAW));
        Predicate where = filter(f, allowed, root, query, cb, today);

        Predicate inTransit = root.get("status").in(ShipmentStatus.IN_TRANSIT, ShipmentStatus.OUT_FOR_DELIVERY);
        Predicate delayed = delayed(root, cb, today);
        Subquery<Long> open = query.subquery(Long.class);
        Root<ShipmentLineEntity> line = open.from(ShipmentLineEntity.class);
        open.select(line.<Long>get("id")).where(cb.equal(line.get("shipment"), root),
                line.get("position").get("status").in(PositionStatus.IN_DELIVERY, PositionStatus.PARTIALLY_RECEIVED));
        Predicate awaiting = cb.and(cb.equal(root.get("status"), ShipmentStatus.DELIVERED), cb.exists(open));

        List<Selection<?>> selections = new ArrayList<>();
        selections.add(count(cb, inTransit).alias("inTransit"));
        selections.add(count(cb, delayed).alias("delayed"));
        selections.add(count(cb, awaiting).alias("awaiting"));
        selections.add(cb.count(root).alias("total"));
        query.multiselect(selections).where(where);
        Tuple row = entityManager.createQuery(query).getSingleResult();
        return new Summary(value(row, "inTransit"), value(row, "delayed"), value(row, "awaiting"),
                value(row, "total"));
    }

    private static Expression<Long> count(CriteriaBuilder cb, Predicate p) {
        return cb.sum(cb.<Long>selectCase().when(p, 1L).otherwise(0L));
    }

    private static long value(Tuple row, String alias) {
        Object v = row.get(alias);
        return v instanceof Number n ? n.longValue() : 0L;
    }

    private static Predicate delayed(Root<ShipmentEntity> root, CriteriaBuilder cb, LocalDate today) {
        return cb.and(
                cb.not(root.get("status").in(ShipmentStatus.DELIVERED, ShipmentStatus.CANCELLED)),
                cb.isNotNull(root.get("etaDate")),
                cb.lessThan(root.<LocalDate>get("etaDate"), today));
    }

    private Predicate filter(ShipmentFilter f, Set<Long> allowed, Root<ShipmentEntity> root,
                             CriteriaQuery<?> query, CriteriaBuilder cb, LocalDate today) {
        List<Predicate> ps = new ArrayList<>();
        if (allowed != null) {
            ps.add(root.get("project").get("id").in(allowed));
        }
        if (f != null) {
            if (f.projectId() != null) {
                ps.add(cb.equal(root.get("project").get("id"), f.projectId()));
            }
            if (f.status() != null) {
                ps.add(cb.equal(root.get("status"), f.status()));
            }
            if (f.carrierCode() != null && !f.carrierCode().isBlank()) {
                ps.add(cb.equal(root.get("carrierCode"), f.carrierCode().trim().toUpperCase(Locale.ROOT)));
            }
            if (f.externalOrderId() != null) {
                ps.add(cb.equal(root.get("externalOrder").get("id"), f.externalOrderId()));
            }
            if (f.positionId() != null) {
                Subquery<Long> sub = query.subquery(Long.class);
                Root<ShipmentLineEntity> l = sub.from(ShipmentLineEntity.class);
                sub.select(l.<Long>get("id")).where(cb.equal(l.get("shipment"), root),
                        cb.equal(l.get("position").get("id"), f.positionId()));
                ps.add(cb.exists(sub));
            }
            if (f.etaFrom() != null) {
                ps.add(cb.greaterThanOrEqualTo(root.<LocalDate>get("etaDate"), f.etaFrom()));
            }
            if (f.etaTo() != null) {
                ps.add(cb.lessThanOrEqualTo(root.<LocalDate>get("etaDate"), f.etaTo()));
            }
            if (f.degraded() != null) {
                Predicate degraded = cb.greaterThanOrEqualTo(root.<Integer>get("consecutiveFailures"),
                        TrackingBackoff.DEGRADED_THRESHOLD);
                ps.add(f.degraded() ? degraded : cb.not(degraded));
            }
            if (f.delayed() != null) {
                Predicate d = delayed(root, cb, today);
                ps.add(f.delayed() ? d : cb.not(d));
            }
            if (f.text() != null && !f.text().isBlank()) {
                String like = "%" + f.text().trim().toLowerCase(Locale.ROOT)
                        .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
                ps.add(cb.or(
                        cb.like(cb.lower(root.<String>get("trackingNumber")), like, '\\'),
                        cb.like(cb.lower(root.<String>get("driverName")), like, '\\')));
            }
        }
        return cb.and(ps.toArray(new Predicate[0]));
    }

    /** {@code null} = unrestricted (ADMIN). */
    private Set<Long> allowedProjectIdsOrNull(Authentication auth) {
        if (auth == null || !auth.isAuthenticated()) {
            return Set.of();
        }
        for (GrantedAuthority ga : auth.getAuthorities()) {
            if ("ROLE_ADMIN".equals(ga.getAuthority())) {
                return null;
            }
        }
        try {
            return access.allowedProjectIds(Long.parseLong(auth.getName().trim()));
        } catch (RuntimeException e) {
            return Set.of();
        }
    }
}
