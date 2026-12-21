package com.foremen.service.procurement.packagefunding;

import java.math.BigDecimal;
import java.math.RoundingMode;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.dao.ClientPaymentDao;
import com.foremen.dao.PackageMaterialFundingDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.PurchasePositionDao;
import com.foremen.dao.model.PurchasePositionEntity;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.PlanActualService;
import com.foremen.service.clientpayment.ClientPaymentKind;

/**
 * FOR-11-08 (R3.5, D2): the funding budget of a package project.
 *
 * <pre>
 * paidWorks     = Σ paidGross of the WORKS payments
 * approvedGross = confirmedValueNet(approved work reports) × (1 + project VAT)
 * unallocated   = max(0, paidWorks − approvedGross)
 * cap           = round2(0.5 × unallocated)
 * remaining     = cap − Σ active fundings
 * </pre>
 */
@Service
public class PackageFundingBudgetService {

    static final String ENTITY_NOT_FOUND = "error.entity.not.found";
    static final BigDecimal DEFAULT_VAT_PERCENT = new BigDecimal("8");
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final BigDecimal CAP_SHARE = new BigDecimal("0.5");

    private final ClientPaymentDao paymentDao;
    private final PackageMaterialFundingDao fundingDao;
    private final PlanActualService planActualService;
    private final ProjectDao projectDao;
    private final PurchasePositionDao positionDao;

    public PackageFundingBudgetService(ClientPaymentDao paymentDao, PackageMaterialFundingDao fundingDao,
                                       PlanActualService planActualService, ProjectDao projectDao,
                                       PurchasePositionDao positionDao) {
        this.positionDao = positionDao;
        this.paymentDao = paymentDao;
        this.fundingDao = fundingDao;
        this.planActualService = planActualService;
        this.projectDao = projectDao;
    }

    @Transactional(readOnly = true)
    public PackageFundingBudget budget(Long projectId) {
        ProjectEntity project = projectDao.findById(projectId).orElseThrow(
                () -> new ForemenApiException(HttpStatus.NOT_FOUND, ENTITY_NOT_FOUND, projectId));
        return compute(project);
    }

    /** The budget plus the gross funding amount of one position of the project (the funding dialog, R3.5). */
    @Transactional(readOnly = true)
    public PackageFundingBudget budget(Long projectId, Long positionId) {
        PackageFundingBudget budget = budget(projectId);
        if (positionId == null) {
            return budget;
        }
        PurchasePositionEntity position = positionDao.findById(positionId).orElse(null);
        if (position == null || !projectId.equals(position.getProject().getId())) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, ENTITY_NOT_FOUND, positionId);
        }
        return budget.withPositionAmount(PackageFundingService.amountGross(position));
    }

    /** Computes the budget of an already loaded project (also used inside the funding transaction). */
    PackageFundingBudget compute(ProjectEntity project) {
        Long projectId = project.getId();
        BigDecimal paidWorks = nz(paymentDao.sumPaidGross(projectId, ClientPaymentKind.WORKS));
        BigDecimal approvedNet = nz(planActualService.confirmedValueNet(projectId));
        BigDecimal vat = project.getVatRate() != null && project.getVatRate().getRate() != null
                ? project.getVatRate().getRate() : DEFAULT_VAT_PERCENT;
        BigDecimal approvedGross = round2(approvedNet.multiply(BigDecimal.ONE.add(vat.divide(HUNDRED, 6,
                RoundingMode.HALF_UP))));
        BigDecimal funded = round2(nz(fundingDao.sumActiveAmount(projectId)));
        return of(round2(paidWorks), approvedGross, funded);
    }

    /** Pure figures from the three inputs (unit-tested without a database). */
    static PackageFundingBudget of(BigDecimal paidWorks, BigDecimal approvedGross, BigDecimal funded) {
        BigDecimal unallocated = paidWorks.subtract(approvedGross).max(BigDecimal.ZERO);
        BigDecimal cap = round2(unallocated.multiply(CAP_SHARE));
        return new PackageFundingBudget(paidWorks, approvedGross, round2(unallocated), cap, funded,
                cap.subtract(funded), null);
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static BigDecimal round2(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }
}
