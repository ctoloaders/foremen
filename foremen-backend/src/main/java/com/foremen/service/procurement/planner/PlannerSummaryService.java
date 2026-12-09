package com.foremen.service.procurement.planner;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.dao.model.ClientProformaLineEntity;
import com.foremen.dao.model.ExternalOrderLineEntity;
import com.foremen.dao.model.PositionApprovalRoundEntity;
import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.PurchasePositionEntity;
import com.foremen.dao.model.ShipmentLineEntity;
import com.foremen.dao.model.ShipmentStatus;
import com.foremen.service.procurement.approval.ApprovalRoundKind;
import com.foremen.service.procurement.approval.ApprovalRoundStatus;
import com.foremen.service.procurement.externalorder.ExternalOrderStatus;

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
 * FOR-11-07b (R4.2, R5.2, R21.4): quick-set counters and Purchases KPIs of {@code GET
 * /api/purchase-positions/planner/summary}, aggregated in one SQL statement over the same
 * {@link Specification} as the planner list ({@link PlannerQueryService#specification}), so scope, ABAC filters
 * and counters cannot drift from the rows.
 *
 * <p>The chain status of the frontend ({@code chainStatus.ts}) is mirrored as exclusive predicates:
 * slot (no planned and no actual material) is REQUIREMENT first; then the position status decides, with the
 * latest live document refining it (latest = highest id, as {@link PositionChainAssembler}): an open approval
 * round of kind ANALOG, a DRAFT external order, a shipment in EXCEPTION or a late position.
 *
 * <p>Definitions (the {@code stage} filter restricts every KPI but never {@code stageCounts}):
 * <ul>
 *   <li>{@code positions}: positions in the stage;</li>
 *   <li>{@code waitingForAction}: positions whose chain status has a primary action for the caller's role
 *       group in the {@code rowAction.ts} table, plus (MANAGER and ADMIN) extra purchases without a proforma;
 *       roles outside MANAGER/ADMIN/BUYER/FINANCIER/FOREMAN get 0. The resource-grant check of the frontend
 *       is not repeated (every listed action targets a resource its role group holds);</li>
 *   <li>{@code readyForProforma}: ACCEPTED positions (with no active proforma line);</li>
 *   <li>{@code delayed}: IN_DELIVERY positions that are late or whose latest shipment is in EXCEPTION.</li>
 * </ul>
 */
@Service
public class PlannerSummaryService {

    /** Quick sets, spelled as {@code STAGE_IDS} of stageSets.ts. */
    public enum Stage {
        ALL, REQUIREMENT, APPROVAL, PROFORMA, PURCHASE, DELIVERY, RECEIPT;

        public static Stage parse(String value) {
            if (value == null || value.isBlank()) {
                return ALL;
            }
            try {
                return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return ALL;
            }
        }
    }

    /** The chain statuses of {@code chainStatus.ts}. */
    enum Chain {
        REQUIREMENT, PLANNED, WAITING_CLIENT, ANALOG_WAITING_CLIENT, ACCEPTED, WAITING_PAYMENT, AT_BUYER,
        SUPPLY_FORMING, WAITING_SUPPLIER_PAYMENT, WAITING_CARRIER, IN_TRANSIT, DELAYED, PARTLY_RECEIVED,
        RECEIVED, DELIVERED_UNPAID, CANCELLED
    }

    /** Response of the endpoint. */
    public record Summary(Map<String, Long> stageCounts, long positions, long waitingForAction,
                          long readyForProforma, long delayed) {
    }

    private static final Map<Stage, Set<Chain>> STAGE_CHAINS = new EnumMap<>(Stage.class);
    private static final Map<String, Set<Chain>> ACTIONABLE = Map.of(
            "MANAGER", EnumSet.of(Chain.REQUIREMENT, Chain.PLANNED, Chain.WAITING_CLIENT,
                    Chain.ANALOG_WAITING_CLIENT, Chain.ACCEPTED, Chain.WAITING_PAYMENT, Chain.IN_TRANSIT,
                    Chain.DELAYED, Chain.DELIVERED_UNPAID, Chain.PARTLY_RECEIVED),
            "BUYER", EnumSet.of(Chain.AT_BUYER, Chain.SUPPLY_FORMING, Chain.WAITING_SUPPLIER_PAYMENT,
                    Chain.WAITING_CARRIER, Chain.IN_TRANSIT, Chain.DELAYED),
            "FINANCIER", EnumSet.of(Chain.WAITING_PAYMENT),
            "FOREMAN", EnumSet.of(Chain.PARTLY_RECEIVED));
    /** Position statuses on the buyer's side of the chain ({@code BUYER_SIDE} of chainStatus.ts). */
    private static final Set<PositionStatus> BUYER_SIDE = EnumSet.of(PositionStatus.WITH_BUYER,
            PositionStatus.ORDERED, PositionStatus.SUPPLIER_PAID, PositionStatus.IN_DELIVERY,
            PositionStatus.PARTIALLY_RECEIVED, PositionStatus.RECEIVED);

    static {
        STAGE_CHAINS.put(Stage.ALL, EnumSet.allOf(Chain.class));
        STAGE_CHAINS.put(Stage.REQUIREMENT, EnumSet.of(Chain.REQUIREMENT));
        STAGE_CHAINS.put(Stage.APPROVAL,
                EnumSet.of(Chain.PLANNED, Chain.WAITING_CLIENT, Chain.ANALOG_WAITING_CLIENT));
        // FOR-11-07b bug-report R1 #3: only positions ready for a proforma (ACCEPTED, no active proforma line).
        STAGE_CHAINS.put(Stage.PROFORMA, EnumSet.of(Chain.ACCEPTED));
        STAGE_CHAINS.put(Stage.PURCHASE, EnumSet.of(Chain.AT_BUYER, Chain.SUPPLY_FORMING,
                Chain.WAITING_SUPPLIER_PAYMENT, Chain.WAITING_CARRIER));
        STAGE_CHAINS.put(Stage.DELIVERY, EnumSet.of(Chain.IN_TRANSIT, Chain.DELAYED));
        STAGE_CHAINS.put(Stage.RECEIPT,
                EnumSet.of(Chain.PARTLY_RECEIVED, Chain.RECEIVED, Chain.DELIVERED_UNPAID));
    }

    private final EntityManager entityManager;
    private final PlannerQueryService queryService;
    private final PlannerSliceRules sliceRules;

    public PlannerSummaryService(EntityManager entityManager, PlannerQueryService queryService,
                                 PlannerSliceRules sliceRules) {
        this.entityManager = entityManager;
        this.queryService = queryService;
        this.sliceRules = sliceRules;
    }

    @Transactional(readOnly = true)
    public Summary summary(PlannerFilter filter, Stage stage, Authentication auth) {
        Stage st = stage == null ? Stage.ALL : stage;
        Specification<PurchasePositionEntity> spec = queryService.specification(filter, auth);
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<Tuple> query = cb.createTupleQuery();
        Root<PurchasePositionEntity> root = query.from(PurchasePositionEntity.class);
        Predicate base = spec.toPredicate(root, query, cb);
        LocalDate today = sliceRules.today();

        Map<Chain, Predicate> conditions = conditions(root, query, cb, today);
        Predicate extra = extraPurchase(root, query, cb);
        List<Selection<?>> selections = new ArrayList<>();
        selections.add(count(cb, base).alias("ALL"));
        for (Chain c : Chain.values()) {
            selections.add(count(cb, cb.and(base, conditions.get(c))).alias("n_" + c.name()));
        }
        for (Chain c : Chain.values()) {
            selections.add(count(cb, cb.and(base, conditions.get(c), extra)).alias("x_" + c.name()));
        }
        query.multiselect(selections);
        Tuple row = entityManager.createQuery(query).getSingleResult();

        Map<Chain, Long> n = new EnumMap<>(Chain.class);
        Map<Chain, Long> x = new EnumMap<>(Chain.class);
        for (Chain c : Chain.values()) {
            n.put(c, value(row, "n_" + c.name()));
        }
        for (Chain c : Chain.values()) {
            x.put(c, value(row, "x_" + c.name()));
        }
        Map<String, Long> counts = new LinkedHashMap<>();
        counts.put(Stage.ALL.name(), value(row, "ALL"));
        for (Stage s : Stage.values()) {
            if (s != Stage.ALL) {
                counts.put(s.name(), sum(n, STAGE_CHAINS.get(s)));
            }
        }
        Set<Chain> inStage = STAGE_CHAINS.get(st);
        long positions = st == Stage.ALL ? counts.get(Stage.ALL.name()) : sum(n, inStage);
        long ready = inStage.contains(Chain.ACCEPTED) ? n.get(Chain.ACCEPTED) : 0L;
        long delayed = inStage.contains(Chain.DELAYED) ? n.get(Chain.DELAYED) : 0L;
        return new Summary(counts, positions, waiting(roleGroup(auth), inStage, n, x), ready, delayed);
    }

    private static long waiting(String group, Set<Chain> inStage, Map<Chain, Long> n, Map<Chain, Long> x) {
        if (group == null) {
            return 0L;
        }
        long total = 0L;
        for (Chain c : inStage) {
            if (ACTIONABLE.get(group).contains(c)) {
                total += n.get(c);
            } else if ("MANAGER".equals(group)) {
                // extra purchase without a proforma: addToProforma takes precedence for MANAGER / ADMIN
                total += x.get(c);
            }
        }
        return total;
    }

    // ------------------------------------------------------------ predicates

    private static Expression<Long> count(CriteriaBuilder cb, Predicate p) {
        return cb.sum(cb.<Long>selectCase().when(p, 1L).otherwise(0L));
    }

    private static long value(Tuple row, String alias) {
        Object v = row.get(alias);
        return v instanceof Number num ? num.longValue() : 0L;
    }

    private static long sum(Map<Chain, Long> n, Set<Chain> chains) {
        long total = 0L;
        for (Chain c : chains) {
            total += n.get(c);
        }
        return total;
    }

    private Map<Chain, Predicate> conditions(Root<PurchasePositionEntity> root, CriteriaQuery<?> query,
                                             CriteriaBuilder cb, LocalDate today) {
        // FOR-11-07b bug-report R1 #1: a slot is a material-less position still in PLANNED; once sent as a model
        // choice (PROPOSED) it waits for the client like any other position.
        Predicate slot = cb.and(cb.isNull(root.get("plannedMaterial")), cb.isNull(root.get("actualMaterial")),
                cb.equal(root.get("status"), PositionStatus.PLANNED));
        Predicate nonSlot = cb.not(slot);
        Expression<PositionStatus> status = root.get("status");
        Predicate analog = latest(root, query, cb, PositionApprovalRoundEntity.class, "position",
                l -> cb.equal(l.get("status"), ApprovalRoundStatus.OPEN),
                l -> cb.equal(l.get("kind"), ApprovalRoundKind.ANALOG), l -> l.<Long>get("id"));
        Predicate draft = latest(root, query, cb, ExternalOrderLineEntity.class, "position",
                l -> cb.notEqual(l.get("externalOrder").get("status"), ExternalOrderStatus.CANCELLED),
                l -> cb.equal(l.get("externalOrder").get("status"), ExternalOrderStatus.DRAFT),
                l -> l.get("externalOrder").<Long>get("id"));
        Predicate exception = latest(root, query, cb, ShipmentLineEntity.class, "position",
                l -> cb.notEqual(l.get("shipment").get("status"), ShipmentStatus.CANCELLED),
                l -> cb.equal(l.get("shipment").get("status"), ShipmentStatus.EXCEPTION),
                l -> l.get("shipment").<Long>get("id"));
        Predicate delayed = cb.or(exception, PlannerSliceRules.latePredicate(root, cb, today));
        // FOR-11-07b bug-report R8 #30c: a formed delivery without its carrier still waits for the carrier.
        Predicate noCarrier = latest(root, query, cb, ShipmentLineEntity.class, "position",
                l -> cb.notEqual(l.get("shipment").get("status"), ShipmentStatus.CANCELLED),
                l -> cb.and(cb.equal(l.get("shipment").get("status"), ShipmentStatus.CREATED),
                        cb.isNull(l.get("shipment").get("carrierCode"))),
                l -> l.get("shipment").<Long>get("id"));
        Predicate inDelivery = cb.equal(status, PositionStatus.IN_DELIVERY);
        Predicate unpaid = cb.isTrue(root.<Boolean>get("clientUnpaid"));

        Map<Chain, Predicate> m = new EnumMap<>(Chain.class);
        m.put(Chain.REQUIREMENT, slot);
        m.put(Chain.CANCELLED, cb.and(nonSlot, cb.equal(status, PositionStatus.CANCELLED)));
        m.put(Chain.PLANNED, cb.and(nonSlot, cb.equal(status, PositionStatus.PLANNED)));
        m.put(Chain.WAITING_CLIENT, cb.and(nonSlot, cb.equal(status, PositionStatus.PROPOSED), cb.not(analog)));
        m.put(Chain.ANALOG_WAITING_CLIENT, cb.and(nonSlot, cb.equal(status, PositionStatus.PROPOSED), analog));
        m.put(Chain.ACCEPTED, cb.and(nonSlot, cb.equal(status, PositionStatus.ACCEPTED),
                cb.not(cb.exists(activeProformaLine(root, query, cb)))));
        m.put(Chain.WAITING_PAYMENT, cb.and(nonSlot, cb.equal(status, PositionStatus.IN_PROFORMA)));
        Predicate withBuyer = status.in(PositionStatus.WITH_BUYER, PositionStatus.CLIENT_PAID);
        m.put(Chain.AT_BUYER, cb.and(nonSlot, withBuyer, cb.not(draft)));
        m.put(Chain.SUPPLY_FORMING, cb.and(nonSlot, withBuyer, draft));
        m.put(Chain.WAITING_SUPPLIER_PAYMENT, cb.and(nonSlot, cb.equal(status, PositionStatus.ORDERED)));
        m.put(Chain.WAITING_CARRIER, cb.and(nonSlot, cb.or(cb.equal(status, PositionStatus.SUPPLIER_PAID),
                cb.and(inDelivery, noCarrier))));
        m.put(Chain.IN_TRANSIT, cb.and(nonSlot, inDelivery, cb.not(noCarrier), cb.not(delayed)));
        m.put(Chain.DELAYED, cb.and(nonSlot, inDelivery, cb.not(noCarrier), delayed));
        m.put(Chain.PARTLY_RECEIVED, cb.and(nonSlot, cb.equal(status, PositionStatus.PARTIALLY_RECEIVED)));
        m.put(Chain.RECEIVED, cb.and(nonSlot, cb.equal(status, PositionStatus.RECEIVED), cb.not(unpaid)));
        m.put(Chain.DELIVERED_UNPAID, cb.and(nonSlot, cb.equal(status, PositionStatus.RECEIVED), unpaid));
        return m;
    }

    /** {@code isExtraPurchase}: buyer-side, unpaid by the client, not a slot, no active proforma line. */
    private static Predicate extraPurchase(Root<PurchasePositionEntity> root, CriteriaQuery<?> query,
                                           CriteriaBuilder cb) {
        return cb.and(
                cb.or(cb.isNotNull(root.get("plannedMaterial")), cb.isNotNull(root.get("actualMaterial"))),
                cb.isTrue(root.<Boolean>get("clientUnpaid")),
                root.get("status").in(BUYER_SIDE),
                cb.not(cb.exists(activeProformaLine(root, query, cb))));
    }

    private static Subquery<Long> activeProformaLine(Root<PurchasePositionEntity> root, CriteriaQuery<?> query,
                                                     CriteriaBuilder cb) {
        Subquery<Long> sub = query.subquery(Long.class);
        Root<ClientProformaLineEntity> line = sub.from(ClientProformaLineEntity.class);
        sub.select(line.<Long>get("id")).where(cb.equal(line.get("position"), root),
                cb.isTrue(line.<Boolean>get("active")));
        return sub;
    }

    /**
     * True when the latest live document of the position (highest id among the rows {@code live} keeps)
     * satisfies {@code condition}.
     */
    private static <T> Predicate latest(Root<PurchasePositionEntity> root, CriteriaQuery<?> query,
                                        CriteriaBuilder cb, Class<T> type, String positionAttribute,
                                        Function<Root<T>, Predicate> live,
                                        Function<Root<T>, Predicate> condition,
                                        Function<Root<T>, Expression<Long>> idOf) {
        Subquery<Long> sub = query.subquery(Long.class);
        Root<T> l = sub.from(type);
        Subquery<Long> max = sub.subquery(Long.class);
        Root<T> l2 = max.from(type);
        max.select(cb.max(idOf.apply(l2))).where(cb.equal(l2.get(positionAttribute), root), live.apply(l2));
        sub.select(idOf.apply(l)).where(cb.equal(l.get(positionAttribute), root), live.apply(l),
                condition.apply(l), cb.equal(idOf.apply(l), max));
        return cb.exists(sub);
    }

    private static String roleGroup(Authentication auth) {
        if (auth == null || !auth.isAuthenticated()) {
            return null;
        }
        for (GrantedAuthority ga : auth.getAuthorities()) {
            String a = ga.getAuthority();
            if ("ROLE_ADMIN".equals(a) || "ROLE_MANAGER".equals(a)) {
                return "MANAGER";
            }
        }
        for (GrantedAuthority ga : auth.getAuthorities()) {
            String a = ga.getAuthority();
            if ("ROLE_BUYER".equals(a)) {
                return "BUYER";
            }
            if ("ROLE_FINANCIER".equals(a)) {
                return "FINANCIER";
            }
            if ("ROLE_FOREMAN".equals(a)) {
                return "FOREMAN";
            }
        }
        return null;
    }
}
