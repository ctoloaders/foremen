package com.foremen.service.procurement.packagefunding;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.dao.PackageMaterialFundingDao;
import com.foremen.dao.PurchasePositionDao;
import com.foremen.dao.model.FinishingMaterialEntity;
import com.foremen.dao.model.PackageMaterialFundingEntity;
import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.PurchasePositionEntity;
import com.foremen.dao.model.SourcingPath;
import com.foremen.dao.model.UserEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.PurchasePositionService;
import com.foremen.service.procurement.PositionLabel;
import com.foremen.service.procurement.position.PositionLifecycleService;
import com.foremen.service.procurement.position.PositionTransitionPolicy.Actor;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;

/**
 * FOR-11-08 (R3): funds a client-approved {@code PACKAGE} position from the paid works money of its project,
 * inside the cap of {@link PackageFundingBudgetService}. One transaction: eligibility, project row lock (so
 * two parallel fundings cannot exceed the cap), amount, cap check, funding row, system transition
 * {@code ACCEPTED -> WITH_BUYER}, {@link PackageFundedEvent}.
 */
@Service
public class PackageFundingService {

    static final String NOT_ELIGIBLE = "error.packageFunding.notEligible";
    static final String CAP_EXCEEDED = "error.packageFunding.capExceeded";
    static final String NOT_FOUND = "error.purchasePosition.notFound";
    static final BigDecimal DEFAULT_PURCHASE_VAT_PERCENT = new BigDecimal("23");
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private final PurchasePositionDao positionDao;
    private final PurchasePositionService positionService;
    private final PackageMaterialFundingDao fundingDao;
    private final PackageFundingBudgetService budgetService;
    private final PositionLifecycleService lifecycle;
    private final com.foremen.dao.ClientProformaLineDao proformaLineDao;
    private final ApplicationEventPublisher events;

    @PersistenceContext
    private EntityManager entityManager;

    public PackageFundingService(PurchasePositionDao positionDao, PurchasePositionService positionService,
                                 PackageMaterialFundingDao fundingDao, PackageFundingBudgetService budgetService,
                                 PositionLifecycleService lifecycle,
                                 com.foremen.dao.ClientProformaLineDao proformaLineDao,
                                 ApplicationEventPublisher events) {
        this.positionDao = positionDao;
        this.positionService = positionService;
        this.fundingDao = fundingDao;
        this.budgetService = budgetService;
        this.lifecycle = lifecycle;
        this.proformaLineDao = proformaLineDao;
        this.events = events;
    }

    @Transactional
    public PackageFundingResult fund(Long positionId) {
        positionService.assertProjectAccess(positionId);
        PurchasePositionEntity position = positionDao.findById(positionId)
                .orElseThrow(() -> new ForemenApiException(HttpStatus.NOT_FOUND, NOT_FOUND));
        ProjectEntity project = position.getProject();
        // Serialize every funding of the project: the cap check and the insert run under this row lock (R3.8).
        entityManager.find(ProjectEntity.class, project.getId(), LockModeType.PESSIMISTIC_WRITE);
        entityManager.refresh(position);
        requireEligible(position, project);
        BigDecimal amount = amountGross(position);
        if (amount == null || amount.signum() <= 0) {
            throw new ForemenApiException(HttpStatus.CONFLICT, NOT_ELIGIBLE);
        }
        PackageFundingBudget budget = budgetService.compute(project);
        if (budget.funded().add(amount).compareTo(budget.cap()) > 0) {
            throw new ForemenApiException(HttpStatus.CONFLICT, CAP_EXCEEDED);
        }
        PackageMaterialFundingEntity funding = new PackageMaterialFundingEntity();
        funding.setProject(project);
        funding.setPosition(position);
        funding.setAmountGross(amount);
        funding = fundingDao.save(funding);
        entityManager.flush();
        lifecycle.transition(positionId, PositionStatus.WITH_BUYER, Actor.SYSTEM);
        events.publishEvent(new PackageFundedEvent(positionId, project.getId(),
                PositionLabel.of(position, true), project.getName()));
        return new PackageFundingResult(funding.getId(), positionId, PositionStatus.WITH_BUYER, amount,
                budgetService.compute(project));
    }

    /** R3.1: PACKAGE, ACCEPTED, package project, not funded yet, on no proforma. */
    private void requireEligible(PurchasePositionEntity p, ProjectEntity project) {
        boolean ok = p.getSourcingPath() == SourcingPath.PACKAGE
                && p.getStatus() == PositionStatus.ACCEPTED
                && project.isPackageApplied()
                && fundingDao.findActiveByPositionId(p.getId()).isEmpty()
                && proformaLineDao.findActiveByPositionId(p.getId()).isEmpty();
        if (!ok) {
            throw new ForemenApiException(HttpStatus.CONFLICT, NOT_ELIGIBLE);
        }
    }

    /**
     * R3.2: {@code plannedPurchasePrice × quantity} converted to gross, else {@code catalog retail gross ×
     * quantity}; {@code null} when neither price exists.
     */
    static BigDecimal amountGross(PurchasePositionEntity p) {
        BigDecimal qty = p.getQuantity();
        if (qty == null) {
            return null;
        }
        BigDecimal unitGross;
        if (p.getPlannedPurchasePrice() != null) {
            BigDecimal vat = p.getPurchaseVatRate() != null && p.getPurchaseVatRate().getRate() != null
                    ? p.getPurchaseVatRate().getRate() : DEFAULT_PURCHASE_VAT_PERCENT;
            unitGross = p.getPlannedPurchasePrice().multiply(BigDecimal.ONE.add(vat.divide(HUNDRED, 6,
                    RoundingMode.HALF_UP)));
        } else {
            FinishingMaterialEntity m = p.getPlannedMaterial();
            if (m == null) {
                return null;
            }
            unitGross = m.getRetailGross() != null ? m.getRetailGross()
                    : m.getRetailNet() == null ? null : m.getRetailNet().multiply(BigDecimal.ONE.add(
                    DEFAULT_PURCHASE_VAT_PERCENT.divide(HUNDRED, 6, RoundingMode.HALF_UP)));
            if (unitGross == null) {
                return null;
            }
        }
        return unitGross.multiply(qty).setScale(2, RoundingMode.HALF_UP);
    }

    /** R3.6: the amount of an ordered position is its actual purchase total (gross). */
    static BigDecimal actualAmountGross(PurchasePositionEntity p) {
        if (p.getActualPurchasePrice() == null || p.getOrderedQuantity() == null
                || p.getOrderedQuantity().signum() <= 0) {
            return null;
        }
        BigDecimal vat = p.getPurchaseVatRate() != null && p.getPurchaseVatRate().getRate() != null
                ? p.getPurchaseVatRate().getRate() : DEFAULT_PURCHASE_VAT_PERCENT;
        return p.getActualPurchasePrice().multiply(BigDecimal.ONE.add(vat.divide(HUNDRED, 6, RoundingMode.HALF_UP)))
                .multiply(p.getOrderedQuantity()).setScale(2, RoundingMode.HALF_UP);
    }

    /** R3.6: re-prices the active funding of a position that was just ordered. */
    @Transactional
    public void onOrdered(Long positionId) {
        PurchasePositionEntity p = positionDao.findById(positionId).orElse(null);
        if (p == null || p.getSourcingPath() != SourcingPath.PACKAGE) {
            return;
        }
        BigDecimal actual = actualAmountGross(p);
        if (actual == null) {
            return;
        }
        fundingDao.findActiveByPositionId(positionId).ifPresent(f -> {
            f.setAmountGross(actual);
            fundingDao.save(f);
        });
    }

    /** R3.7: reverses the active funding of a position cancelled before it was ordered. */
    @Transactional
    public void onCancelled(Long positionId) {
        fundingDao.findActiveByPositionId(positionId).ifPresent(f -> {
            f.setReversedAt(OffsetDateTime.now());
            Long userId = currentUserId();
            if (userId != null) {
                f.setReversedBy(entityManager.getReference(UserEntity.class, userId));
            }
            fundingDao.save(f);
        });
    }

    private static Long currentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            return null;
        }
        try {
            return Long.parseLong(auth.getName().trim());
        } catch (RuntimeException e) {
            return null;
        }
    }
}
