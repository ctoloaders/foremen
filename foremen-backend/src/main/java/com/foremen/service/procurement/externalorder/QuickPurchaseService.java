package com.foremen.service.procurement.externalorder;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.dao.ExternalOrderLineDao;
import com.foremen.dao.PurchasePositionDao;
import com.foremen.dao.model.FinishingMaterialEntity;
import com.foremen.dao.model.MaterialSellerEntity;
import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.PurchasePositionEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.model.ExternalOrderLineServiceModel;
import com.foremen.service.model.ExternalOrderServiceExtendedModel;
import com.foremen.service.procurement.PositionLabel;
import com.foremen.service.procurement.access.ProcurementProjectAccess;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

/**
 * FOR-11-06 R11: turns a selection of {@code WITH_BUYER} positions of ONE project into {@code DRAFT}
 * external orders, one per seller, in one transaction (all or nothing). Orders only: a shipment cannot
 * exist before the supplier is paid. Lines go through {@link ExternalOrderService#create}, so every
 * order rule (coverage, ceiling, VAT, delivery allocation, audit) is the one of the draft editor.
 */
@Service
public class QuickPurchaseService {

    static final String MIXED_PROJECTS = "error.quickPurchase.mixedProjects";
    static final String SELLER_REQUIRED = "error.quickPurchase.sellerRequired";
    static final String PRICE_REQUIRED = "error.quickPurchase.priceRequired";
    static final String POSITIONS_INVALID = "error.quickPurchase.positions.invalid";
    static final String QUANTITY_EXCEEDS = "error.quickPurchase.quantityExceeds";

    static final int MAX_POSITIONS = 200;

    private final PurchasePositionDao positionDao;
    private final ExternalOrderLineDao lineDao;
    private final ExternalOrderService orderService;
    private final ProcurementProjectAccess projectAccess;
    private final EntityManager entityManager;

    public QuickPurchaseService(PurchasePositionDao positionDao, ExternalOrderLineDao lineDao,
                                ExternalOrderService orderService, ProcurementProjectAccess projectAccess,
                                EntityManager entityManager) {
        this.positionDao = positionDao;
        this.lineDao = lineDao;
        this.orderService = orderService;
        this.projectAccess = projectAccess;
        this.entityManager = entityManager;
    }

    /** Shared header; the delivery cost is placed on the first created order only (it is one cost). */
    public record Header(String referenceNumber, LocalDate expectedShipDate, LocalDate expectedDeliveryDate,
                         BigDecimal deliveryCostNet, Long deliveryVatRateId, String note,
                         DeliveryAllocation deliveryAllocation) {
        /** Pre-FOR-11-07b shape: no delivery distribution mode (PROPORTIONAL). */
        public Header(String referenceNumber, LocalDate expectedShipDate, LocalDate expectedDeliveryDate,
                      BigDecimal deliveryCostNet, Long deliveryVatRateId, String note) {
            this(referenceNumber, expectedShipDate, expectedDeliveryDate, deliveryCostNet, deliveryVatRateId,
                    note, null);
        }
    }

    /**
     * @param positionIds              positions to buy (distinct, one project)
     * @param sellerByPosition         optional seller per position
     * @param defaultSellerId          optional seller for positions without an own one
     * @param acknowledgedPositionIds  positions whose price above the ceiling the buyer acknowledged
     * @param quantityByPosition       optional quantity per position (default: the whole remaining quantity)
     * @param purchaseNetByPosition    optional unit purchase net per position (default: the planned price)
     */
    public record Request(List<Long> positionIds, Map<Long, Long> sellerByPosition, Long defaultSellerId,
                          Set<Long> acknowledgedPositionIds, Header header,
                          Map<Long, BigDecimal> quantityByPosition, Map<Long, BigDecimal> purchaseNetByPosition,
                          Map<Long, Boolean> deliveryShareExcludedByPosition,
                          Map<Long, Long> purchaseVatRateByPosition) {

        /** Shape before FOR-11-03 bug-report R5 #17: no per-position purchase VAT. */
        public Request(List<Long> positionIds, Map<Long, Long> sellerByPosition, Long defaultSellerId,
                       Set<Long> acknowledgedPositionIds, Header header,
                       Map<Long, BigDecimal> quantityByPosition, Map<Long, BigDecimal> purchaseNetByPosition,
                       Map<Long, Boolean> deliveryShareExcludedByPosition) {
            this(positionIds, sellerByPosition, defaultSellerId, acknowledgedPositionIds, header,
                    quantityByPosition, purchaseNetByPosition, deliveryShareExcludedByPosition, null);
        }

        /** FOR-11-07 shape: no per-position delivery-share exclusion. */
        public Request(List<Long> positionIds, Map<Long, Long> sellerByPosition, Long defaultSellerId,
                       Set<Long> acknowledgedPositionIds, Header header,
                       Map<Long, BigDecimal> quantityByPosition, Map<Long, BigDecimal> purchaseNetByPosition) {
            this(positionIds, sellerByPosition, defaultSellerId, acknowledgedPositionIds, header,
                    quantityByPosition, purchaseNetByPosition, null, null);
        }

        /** Pre-FOR-11-07 shape: no quantity and price overrides. */
        public Request(List<Long> positionIds, Map<Long, Long> sellerByPosition, Long defaultSellerId,
                       Set<Long> acknowledgedPositionIds, Header header) {
            this(positionIds, sellerByPosition, defaultSellerId, acknowledgedPositionIds, header, null, null, null, null);
        }
    }

    public record OrderRef(Long id, Long sellerId, int lineCount) {
    }

    public record Result(List<OrderRef> orders) {
    }

    @Transactional
    public Result createOrders(Request request) {
        List<Long> ids = request == null || request.positionIds() == null ? List.of() : request.positionIds();
        if (ids.isEmpty() || ids.size() > MAX_POSITIONS || new HashSet<>(ids).size() != ids.size()
                || ids.stream().anyMatch(Objects::isNull)) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, POSITIONS_INVALID);
        }
        List<PurchasePositionEntity> positions = loadLocked(ids);

        Long projectId = positions.get(0).getProject().getId();
        if (positions.stream().anyMatch(p -> !Objects.equals(p.getProject().getId(), projectId))) {
            throw new ForemenApiException(HttpStatus.CONFLICT, MIXED_PROJECTS);
        }
        requireProjectAccess(projectId);

        Map<Long, Long> sellerByPosition = request.sellerByPosition() == null ? Map.of() : request.sellerByPosition();
        Set<Long> acknowledged = request.acknowledgedPositionIds() == null ? Set.of() : request.acknowledgedPositionIds();

        Map<Long, BigDecimal> quantityByPosition = request.quantityByPosition() == null
                ? Map.of() : request.quantityByPosition();
        Map<Long, BigDecimal> purchaseNetByPosition = request.purchaseNetByPosition() == null
                ? Map.of() : request.purchaseNetByPosition();
        Map<Long, Boolean> excludedByPosition = request.deliveryShareExcludedByPosition() == null
                ? Map.of() : request.deliveryShareExcludedByPosition();
        Map<Long, Long> vatByPosition = request.purchaseVatRateByPosition() == null
                ? Map.of() : request.purchaseVatRateByPosition();
        Map<Long, BigDecimal> coverage = new LinkedHashMap<>();
        if (!quantityByPosition.isEmpty()) {
            for (Object[] row : lineDao.sumQuantityByPositionExcluding(ids, -1L)) {
                coverage.put((Long) row[0], (BigDecimal) row[1]);
            }
        }

        Map<Long, List<PurchasePositionEntity>> groups = new LinkedHashMap<>();
        Set<Long> aboveCeiling = new TreeSet<>();
        for (PurchasePositionEntity p : positions) {
            if (p.getPlannedMaterial() == null) {
                throw conflict(PositionLabel.MATERIAL_REQUIRED, p.getId());
            }
            BigDecimal quantityOverride = quantityByPosition.get(p.getId());
            if (p.getStatus() != PositionStatus.WITH_BUYER
                    || (lineDao.existsLiveByPositionId(p.getId()) && quantityOverride == null)) {
                throw conflict(ExternalOrderService.POSITION_NOT_PURCHASABLE, p.getId());
            }
            // FOR-11-07 bug-report R3 #1: any WITH_BUYER position of "To purchase" may be bought (no request needed).
            if (quantityOverride != null) {
                if (quantityOverride.signum() <= 0) {
                    throw new ForemenApiException(HttpStatus.BAD_REQUEST, POSITIONS_INVALID);
                }
                BigDecimal remaining = ExternalOrderCoverageValidator.remaining(p.getQuantity(),
                        coverage.get(p.getId()));
                if (quantityOverride.setScale(3, RoundingMode.HALF_UP).compareTo(remaining) > 0) {
                    throw conflict(QUANTITY_EXCEEDS, p.getId());
                }
            }
            BigDecimal netOverride = purchaseNetByPosition.get(p.getId());
            if (netOverride != null ? netOverride.signum() < 0
                    : (p.getPlannedPurchasePrice() == null || p.getPlannedPurchasePrice().signum() < 0)) {
                throw conflict(PRICE_REQUIRED, p.getId());
            }
            Long sellerId = sellerOf(p, sellerByPosition, request.defaultSellerId());
            if (sellerId == null) {
                throw conflict(SELLER_REQUIRED, p.getId());
            }
            if (CeilingCheck.exceeds(unitNet(p, netOverride), p.getSalePrice(), CeilingCheck.saleVatOf(p))
                    && !acknowledged.contains(p.getId())) {
                aboveCeiling.add(p.getId());
            }
            groups.computeIfAbsent(sellerId, k -> new ArrayList<>()).add(p);
        }
        if (!aboveCeiling.isEmpty()) {
            throw new ForemenApiException(HttpStatus.CONFLICT, ExternalOrderService.ABOVE_CEILING,
                    aboveCeiling.iterator().next())
                    .withParams(Map.of("ids", List.copyOf(aboveCeiling)));
        }

        List<OrderRef> created = new ArrayList<>(groups.size());
        boolean first = true;
        for (Map.Entry<Long, List<PurchasePositionEntity>> group : groups.entrySet()) {
            ExternalOrderServiceExtendedModel model = new ExternalOrderServiceExtendedModel();
            model.setProjectId(projectId);
            model.setSellerId(group.getKey());
            applyHeader(model, request.header(), first);
            // FOR-11-07b bug-report R8 #30b: the supply is made on the positions' request.
            Set<Long> requestIds = new TreeSet<>();
            for (PurchasePositionEntity p : group.getValue()) {
                if (p.getPurchaseRequest() != null) {
                    requestIds.add(p.getPurchaseRequest().getId());
                }
            }
            if (requestIds.size() == 1) {
                model.setPurchaseRequestId(requestIds.iterator().next());
            }
            model.setLines(group.getValue().stream()
                    .map(p -> line(p, acknowledged, quantityByPosition.get(p.getId()),
                            purchaseNetByPosition.get(p.getId()),
                            Boolean.TRUE.equals(excludedByPosition.get(p.getId())),
                            vatByPosition.get(p.getId())))
                    .toList());
            ExternalOrderServiceExtendedModel order = orderService.create(model);
            created.add(new OrderRef(order.getId(), group.getKey(), group.getValue().size()));
            first = false;
        }
        return new Result(created);
    }

    private List<PurchasePositionEntity> loadLocked(List<Long> ids) {
        Map<Long, PurchasePositionEntity> byId = new LinkedHashMap<>();
        positionDao.findAllByIdIn(ids).forEach(p -> byId.put(p.getId(), p));
        for (Long id : ids) {
            if (!byId.containsKey(id)) {
                throw new ForemenApiException(HttpStatus.NOT_FOUND, ExternalOrderService.POSITION_NOT_FOUND, id);
            }
        }
        List<PurchasePositionEntity> sorted = new ArrayList<>(byId.values());
        sorted.sort((a, b) -> Long.compare(a.getId(), b.getId()));
        for (PurchasePositionEntity p : sorted) {
            entityManager.lock(p, LockModeType.PESSIMISTIC_WRITE);
        }
        return sorted;
    }

    /** Supplied per-position seller, else the default seller, else the planned material's seller. */
    private static Long sellerOf(PurchasePositionEntity p, Map<Long, Long> byPosition, Long defaultSellerId) {
        Long own = byPosition.get(p.getId());
        if (own != null) {
            return own;
        }
        if (defaultSellerId != null) {
            return defaultSellerId;
        }
        FinishingMaterialEntity material = p.getPlannedMaterial();
        MaterialSellerEntity seller = material == null ? null : material.getSeller();
        return seller == null ? null : seller.getId();
    }

    private static BigDecimal unitNet(PurchasePositionEntity p, BigDecimal override) {
        return (override != null ? override : p.getPlannedPurchasePrice())
                .setScale(ExternalOrderService.UNIT_SCALE, RoundingMode.HALF_UP);
    }

    private static ExternalOrderLineServiceModel line(PurchasePositionEntity p, Set<Long> acknowledged,
                                                      BigDecimal quantity, BigDecimal netOverride,
                                                      boolean deliveryShareExcluded, Long purchaseVatRateId) {
        ExternalOrderLineServiceModel l = new ExternalOrderLineServiceModel();
        l.setPositionId(p.getId());
        l.setQuantity(quantity != null ? quantity.setScale(3, RoundingMode.HALF_UP) : p.getQuantity());
        l.setUnitPurchaseNet(unitNet(p, netOverride));
        // FOR-11-03 bug-report R5 #17: the rate the buyer chose (8 % by default in the builder); null lets the
        // order service apply the position / dictionary default.
        l.setPurchaseVatRateId(purchaseVatRateId);
        l.setAboveCeilingAcknowledged(acknowledged.contains(p.getId()));
        l.setDeliveryShareExcluded(deliveryShareExcluded);
        return l;
    }

    private static void applyHeader(ExternalOrderServiceExtendedModel model, Header h, boolean withCost) {
        if (h == null) {
            return;
        }
        model.setReferenceNumber(h.referenceNumber());
        model.setExpectedShipDate(h.expectedShipDate());
        model.setExpectedDeliveryDate(h.expectedDeliveryDate());
        model.setNote(h.note());
        model.setDeliveryAllocation(h.deliveryAllocation());
        if (withCost) {
            model.setDeliveryCostNet(h.deliveryCostNet());
            model.setDeliveryVatRateId(h.deliveryVatRateId());
        }
    }

    /** Non-ADMIN callers reach only their allowed projects; denial is the usual 404. */
    private void requireProjectAccess(Long projectId) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, ExternalOrderService.ENTITY_NOT_FOUND, projectId);
        }
        boolean admin = auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()) || "ADMIN".equals(a.getAuthority()));
        if (admin) {
            return;
        }
        Long userId;
        try {
            userId = Long.parseLong(auth.getName().trim());
        } catch (RuntimeException e) {
            userId = null;
        }
        Set<Long> allowed = userId == null ? null : projectAccess.allowedProjectIds(userId);
        if (allowed == null || !allowed.contains(projectId)) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, ExternalOrderService.ENTITY_NOT_FOUND, projectId);
        }
    }

    private static ForemenApiException conflict(String key, Long id) {
        return new ForemenApiException(HttpStatus.CONFLICT, key, id).withParams(Map.of("id", id));
    }
}
