package com.foremen.service.procurement.packagefunding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.foremen.dao.ClientPaymentDao;
import com.foremen.dao.PackageMaterialFundingDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.VatRateEntity;
import com.foremen.service.PlanActualService;
import com.foremen.service.clientpayment.ClientPaymentKind;

/**
 * FOR-11-08 task 3.2 (R3.5, D2): the budget figures. Validates Requirements 3.5.
 */
@ExtendWith(MockitoExtension.class)
class PackageFundingBudgetServiceTest {

    private static final long PROJECT_ID = 9L;

    @Mock ClientPaymentDao paymentDao;
    @Mock PackageMaterialFundingDao fundingDao;
    @Mock PlanActualService planActualService;
    @Mock ProjectDao projectDao;
    @Mock com.foremen.dao.PurchasePositionDao positionDao;

    private PackageFundingBudgetService service;
    private ProjectEntity project;

    @BeforeEach
    void setUp() {
        service = new PackageFundingBudgetService(paymentDao, fundingDao, planActualService, projectDao, positionDao);
        project = new ProjectEntity();
        project.setId(PROJECT_ID);
        when(projectDao.findById(PROJECT_ID)).thenReturn(Optional.of(project));
    }

    private void vat(String percent) {
        VatRateEntity rate = new VatRateEntity();
        rate.setRate(new BigDecimal(percent));
        project.setVatRate(rate);
    }

    private void figures(String paid, String approvedNet, String funded) {
        when(paymentDao.sumPaidGross(PROJECT_ID, ClientPaymentKind.WORKS)).thenReturn(new BigDecimal(paid));
        when(planActualService.confirmedValueNet(PROJECT_ID)).thenReturn(new BigDecimal(approvedNet));
        when(fundingDao.sumActiveAmount(PROJECT_ID)).thenReturn(new BigDecimal(funded));
    }

    @Test
    @DisplayName("paid 100 000, approved 40 000 (0 % VAT) -> unallocated 60 000, cap 30 000")
    void capIsHalfOfUnallocated() {
        vat("0");
        figures("100000", "40000", "0");

        PackageFundingBudget b = service.budget(PROJECT_ID);

        assertThat(b.paidWorks()).isEqualByComparingTo("100000.00");
        assertThat(b.approvedWorksRevenue()).isEqualByComparingTo("40000.00");
        assertThat(b.unallocated()).isEqualByComparingTo("60000.00");
        assertThat(b.cap()).isEqualByComparingTo("30000.00");
        assertThat(b.remaining()).isEqualByComparingTo("30000.00");
    }

    @Test
    @DisplayName("approved works are converted to gross with the project VAT rate")
    void approvedIsConvertedToGross() {
        vat("8");
        figures("100000", "40000", "5000");

        PackageFundingBudget b = service.budget(PROJECT_ID);

        assertThat(b.approvedWorksRevenue()).isEqualByComparingTo("43200.00");
        assertThat(b.unallocated()).isEqualByComparingTo("56800.00");
        assertThat(b.cap()).isEqualByComparingTo("28400.00");
        assertThat(b.funded()).isEqualByComparingTo("5000.00");
        assertThat(b.remaining()).isEqualByComparingTo("23400.00");
    }

    @Test
    @DisplayName("approved above paid -> cap 0, remaining negative by the funded amount")
    void approvedAbovePaidGivesZeroCap() {
        vat("0");
        figures("10000", "40000", "0");

        PackageFundingBudget b = service.budget(PROJECT_ID);

        assertThat(b.unallocated()).isEqualByComparingTo("0");
        assertThat(b.cap()).isEqualByComparingTo("0");
        assertThat(b.remaining()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("no VAT rate on the project falls back to 8 %")
    void missingVatRateFallsBack() {
        figures("100000", "10000", "0");

        assertThat(service.budget(PROJECT_ID).approvedWorksRevenue()).isEqualByComparingTo("10800.00");
    }
}
