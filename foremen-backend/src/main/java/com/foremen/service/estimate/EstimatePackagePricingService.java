package com.foremen.service.estimate;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.foremen.dao.RoomDao;
import com.foremen.dao.WorkPackageOverrideDao;
import com.foremen.dao.model.EstimateEntity;
import com.foremen.dao.model.ConsumptionBranch;
import com.foremen.dao.model.EstimateLineEntity;
import com.foremen.dao.model.EstimateLineRoomMaterialEntity;
import com.foremen.dao.model.EstimateLineRoomQtyEntity;
import com.foremen.dao.model.LineOrigin;
import com.foremen.dao.model.OfferPackageEntity;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.RoomEntity;
import com.foremen.dao.model.WorkPackageOverrideEntity;

/**
 * Resolves the package pricing of an estimate (FOR-05-04 additional tasks): when the project has an
 * applied package ({@code project.packageApplied} + {@code project.offerPackage}) the net total is
 * {@code package price per m2 x apartment area + extra works beyond the package at the price list}
 * (see {@link EstimatePackagePricing}). Shared by the matrix header and the offer totals so both
 * report the same number.
 *
 * <ul>
 *   <li>Apartment area = the sum of the project's room floor areas.</li>
 *   <li>Works covered by the package = the works with a member {@code WorkPackageOverride} row for
 *       the package; every other assigned work line is an extra, priced at its effective line net.</li>
 * </ul>
 */
@Component
public class EstimatePackagePricingService {

    /** Synthetic key (never a real line id) of the package subtotal in {@link #clientPricesOf}. */
    public static final Long PACKAGE_PRICE_KEY = -1L;

    /** Synthetic key of the client's over-package material value in {@link #clientPricesOf} and the snapshot totals. */
    public static final Long MATERIAL_SURCHARGE_KEY = Long.MIN_VALUE;

    private final RoomDao roomDao;
    private final WorkPackageOverrideDao workPackageOverrideDao;

    public EstimatePackagePricingService(RoomDao roomDao, WorkPackageOverrideDao workPackageOverrideDao) {
        this.roomDao = roomDao;
        this.workPackageOverrideDao = workPackageOverrideDao;
    }

    /**
     * The package pricing of {@code estimate}, or empty when its project has no applied package.
     * Must be called inside a transaction (lazy project / package / lines are traversed).
     */
    public Optional<EstimatePackagePricing.Result> pricingOf(EstimateEntity estimate) {
        ProjectEntity project = estimate == null ? null : estimate.getProject();
        if (project == null || !project.isPackageApplied() || project.getOfferPackage() == null) {
            return Optional.empty();
        }
        OfferPackageEntity offerPackage = project.getOfferPackage();
        Set<Long> memberWorkIds = memberWorkIds(offerPackage.getId());
        List<BigDecimal> extras = new ArrayList<>();
        if (estimate.getLines() != null) {
            for (EstimateLineEntity line : estimate.getLines()) {
                if (line == null || line.getWorkItem() == null) {
                    continue;
                }
                if (!isInPackage(line, memberWorkIds)) {
                    extras.add(line.effectiveValueNet());
                }
            }
        }
        return Optional.of(EstimatePackagePricing.compute(
                offerPackage.getZlM2(), apartmentArea(project.getId()), extras));
    }

    /**
     * The estimate's client-facing net per line for the OFFER totals when a package is applied:
     * the extra works keyed by estimate-line id plus one synthetic {@link #PACKAGE_PRICE_KEY} entry
     * carrying the package subtotal (covered works are folded into it). Empty when no package is
     * applied, in which case the caller keeps the price-list per-line prices. The sum of the values
     * equals {@link EstimatePackagePricing.Result#total()}, so offer and estimate totals agree.
     */
    public Optional<java.util.Map<Long, BigDecimal>> clientPricesOf(EstimateEntity estimate) {
        Optional<EstimatePackagePricing.Result> pricing = pricingOf(estimate);
        if (pricing.isEmpty()) {
            return Optional.empty();
        }
        Set<Long> covered = memberWorkIds(estimate.getProject().getOfferPackage().getId());
        java.util.Map<Long, BigDecimal> prices = new java.util.HashMap<>();
        if (estimate.getLines() != null) {
            for (EstimateLineEntity line : estimate.getLines()) {
                if (line != null && line.getId() != null && line.getWorkItem() != null) {
                    // FOR-05-15 (R1.1-R1.3): In_Package_Work is priced 0 per line, the rest at its net.
                    prices.put(line.getId(), isInPackage(line, covered)
                            ? BigDecimal.ZERO : line.effectiveValueNet());
                }
            }
        }
        prices.put(PACKAGE_PRICE_KEY, pricing.get().packageSubtotal());
        BigDecimal surcharge = materialSurchargeOf(estimate);
        if (surcharge.signum() > 0) {
            prices.put(MATERIAL_SURCHARGE_KEY, surcharge);
        }
        return Optional.of(prices);
    }

    /**
     * FOR-05-15 (R1.4, R4.3): the net value of the finishing materials the client chose outside the package
     * (client-approved, not applied from the package, a concrete material set): the chosen material's catalog net
     * times the row quantity. Zero when the project has no applied package. The offer total is the package lump sum
     * plus the over-package works plus this value.
     */
    public BigDecimal materialSurchargeOf(EstimateEntity estimate) {
        ProjectEntity project = estimate == null ? null : estimate.getProject();
        if (project == null || !project.isPackageApplied() || project.getOfferPackage() == null
                || estimate.getLines() == null) {
            return BigDecimal.ZERO;
        }
        BigDecimal sum = BigDecimal.ZERO;
        for (EstimateLineEntity line : estimate.getLines()) {
            if (line == null || line.getRoomQtys() == null) {
                continue;
            }
            for (EstimateLineRoomQtyEntity roomQty : line.getRoomQtys()) {
                if (roomQty == null || roomQty.getMaterials() == null) {
                    continue;
                }
                for (EstimateLineRoomMaterialEntity m : roomQty.getMaterials()) {
                    if (m.getBranch() != ConsumptionBranch.finishing || !m.isClientApproved()
                            || m.isAppliedFromPackage() || m.getConcreteFinishingMaterial() == null) {
                        continue;
                    }
                    BigDecimal unit = m.getConcreteNet() != null ? m.getConcreteNet()
                            : m.getConcreteFinishingMaterial().getRetailNet();
                    if (unit != null) {
                        sum = sum.add(unit.multiply(EstimateAssignmentService.materialNeed(m)));
                    }
                }
            }
        }
        return sum.setScale(2, java.math.RoundingMode.HALF_UP);
    }

    /**
     * FOR-05-15 (R1.5): a work line is In_Package_Work when its work is a package member AND it was created
     * by applying the package; a line added by hand ({@code MANUAL}) is always over-package.
     */
    public static boolean isInPackage(EstimateLineEntity line, Set<Long> memberWorkIds) {
        return line != null && line.getWorkItem() != null
                && line.getOrigin() == LineOrigin.PACKAGE
                && memberWorkIds.contains(line.getWorkItem().getId());
    }

    /** Ids of the works covered (member) by the package. */
    public Set<Long> memberWorkIds(Long offerPackageId) {
        Set<Long> ids = new HashSet<>();
        for (WorkPackageOverrideEntity override : workPackageOverrideDao.findAllWithWorkItemAndPackage()) {
            if (override.getOfferPackage() != null
                    && offerPackageId != null
                    && offerPackageId.equals(override.getOfferPackage().getId())
                    && Boolean.TRUE.equals(override.getMember())
                    && override.getWorkItem() != null) {
                ids.add(override.getWorkItem().getId());
            }
        }
        return ids;
    }

    /** The apartment area: the sum of the project's room floor areas. */
    public BigDecimal apartmentArea(Long projectId) {
        BigDecimal sum = BigDecimal.ZERO;
        for (RoomEntity room : roomDao.findByProjectId(projectId)) {
            if (room.getFloorArea() != null && room.getFloorArea().signum() > 0) {
                sum = sum.add(room.getFloorArea());
            }
        }
        return sum;
    }
}
