package com.foremen.controller.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.foremen.dao.PackageMaterialFundingDao;
import com.foremen.dao.model.ClientPaymentEntity;
import com.foremen.dao.model.PackageMaterialFundingEntity;
import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectStatus;
import com.foremen.dao.model.PurchasePositionEntity;
import com.foremen.dao.model.SourcingPath;
import com.foremen.dao.model.UserEntity;
import com.foremen.service.clientpayment.ClientPaymentKind;
import com.foremen.service.procurement.position.PositionLifecycleService;
import com.foremen.service.procurement.position.PositionTransitionPolicy.Actor;

/**
 * FOR-11-08 tasks 3.3, 3.4, 3.6 - funding of PACKAGE positions from paid works money: eligibility, cap,
 * system transition, reversal on cancel, actual-price update, access.
 *
 * <p>Money: a position costs {@code 80 net x 1.23 x 5 = 492.00 gross}; a project with paid works 2000 and no
 * approved works has the cap 1000, so two positions fit and the third does not.
 *
 * <p>Repeatability: unique per-run data inside a rolled-back transaction.
 *
 * <p>Validates Requirements 3.1-3.4, 3.6-3.8.
 */
class PackageFundingIntegrationTest extends ProcurementIntegrationTestBase {

    private static final String PL_CAP = "Przekroczono limit: na materiały pakietu można przeznaczyć najwyżej "
            + "połowę nierozdzielonych wpłat za prace.";
    private static final String PL_NOT_ELIGIBLE = "Tej pozycji nie można opłacić z wpłat za prace.";

    @Autowired
    private PackageMaterialFundingDao fundingDao;
    @Autowired
    private PositionLifecycleService lifecycle;

    private ProjectEntity project;

    @BeforeEach
    void packageProject() {
        project = project(ProjectStatus.ACTIVE);
        project.setPackageApplied(true);
        project.setVatRate(vat8);
        em.flush();
    }

    private void paidWorks(String paidGross) {
        ClientPaymentEntity payment = new ClientPaymentEntity(ClientPaymentKind.WORKS, "PAID");
        payment.setProject(project);
        payment.setAmountGross(new BigDecimal(paidGross));
        payment.setPaidGross(new BigDecimal(paidGross));
        em.persist(payment);
        em.flush();
    }

    private PurchasePositionEntity accepted() {
        return position(project, SourcingPath.PACKAGE, PositionStatus.ACCEPTED);
    }

    private ResultActions fund(Long id, RequestPostProcessor auth) throws Exception {
        var req = post(POSITIONS + "/" + id + "/fund-from-works").header("Accept-Language", "pl");
        return mockMvc.perform(auth == null ? req : req.with(auth));
    }

    private PurchasePositionEntity stored(PurchasePositionEntity p) {
        em.flush();
        em.clear();
        return em.find(PurchasePositionEntity.class, p.getId());
    }

    @Test
    @DisplayName("funding within the cap stores a funding row and moves the position to WITH_BUYER")
    void fundWithinCap() throws Exception {
        paidWorks("2000.00");
        PurchasePositionEntity pos = accepted();

        fund(pos.getId(), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WITH_BUYER"))
                .andExpect(jsonPath("$.amountGross").value(492.00))
                .andExpect(jsonPath("$.budget.cap").value(1000.00))
                .andExpect(jsonPath("$.budget.funded").value(492.00))
                .andExpect(jsonPath("$.budget.remaining").value(508.00));

        assertThat(stored(pos).getStatus()).isEqualTo(PositionStatus.WITH_BUYER);
        PackageMaterialFundingEntity funding = fundingDao.findActiveByPositionId(pos.getId()).orElseThrow();
        assertThat(funding.getAmountGross()).isEqualByComparingTo("492.00");
        assertThat(funding.getProject().getId()).isEqualTo(project.getId());
        assertThat(fundingDao.sumActiveAmount(project.getId())).isEqualByComparingTo("492.00");
    }

    @Test
    @DisplayName("over the cap -> 409 capExceeded, the position and the funded total stay unchanged")
    void overCapIsRejected() throws Exception {
        paidWorks("2000.00");
        PurchasePositionEntity a = accepted();
        PurchasePositionEntity b = accepted();
        PurchasePositionEntity c = accepted();
        fund(a.getId(), null).andExpect(status().isOk());
        fund(b.getId(), null).andExpect(status().isOk());

        fund(c.getId(), null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(PL_CAP));

        assertThat(stored(c).getStatus()).isEqualTo(PositionStatus.ACCEPTED);
        assertThat(fundingDao.findActiveByPositionId(c.getId())).isEmpty();
        assertThat(fundingDao.sumActiveAmount(project.getId())).isEqualByComparingTo("984.00");
    }

    @Test
    @DisplayName("no paid works -> cap 0 -> 409 capExceeded")
    void noPaidWorksMeansZeroCap() throws Exception {
        PurchasePositionEntity pos = accepted();

        fund(pos.getId(), null).andExpect(status().isConflict()).andExpect(jsonPath("$.message").value(PL_CAP));
        assertThat(stored(pos).getStatus()).isEqualTo(PositionStatus.ACCEPTED);
    }

    @Test
    @DisplayName("not eligible: AGREED, PLANNED PACKAGE, already funded, non-package project -> 409 notEligible")
    void notEligible() throws Exception {
        paidWorks("100000.00");
        PurchasePositionEntity agreed = position(project, SourcingPath.AGREED, PositionStatus.ACCEPTED);
        PurchasePositionEntity planned = position(project, SourcingPath.PACKAGE, PositionStatus.PLANNED);
        PurchasePositionEntity funded = accepted();
        fund(funded.getId(), null).andExpect(status().isOk());

        fund(agreed.getId(), null).andExpect(status().isConflict()).andExpect(jsonPath("$.message").value(PL_NOT_ELIGIBLE));
        fund(planned.getId(), null).andExpect(status().isConflict()).andExpect(jsonPath("$.message").value(PL_NOT_ELIGIBLE));
        fund(funded.getId(), null).andExpect(status().isConflict()).andExpect(jsonPath("$.message").value(PL_NOT_ELIGIBLE));

        ProjectEntity plain = project(ProjectStatus.ACTIVE);
        PurchasePositionEntity inPlain = position(plain, SourcingPath.PACKAGE, PositionStatus.ACCEPTED);
        fund(inPlain.getId(), null).andExpect(status().isConflict()).andExpect(jsonPath("$.message").value(PL_NOT_ELIGIBLE));
        assertThat(stored(agreed).getStatus()).isEqualTo(PositionStatus.ACCEPTED);
    }

    @Test
    @DisplayName("the amount falls back to the catalog retail gross when no planned purchase price is set")
    void catalogPriceFallback() throws Exception {
        paidWorks("100000.00");
        PurchasePositionEntity pos = accepted();
        pos.setPlannedPurchasePrice(null);
        pos.getPlannedMaterial().setRetailGross(new BigDecimal("100.00"));
        em.flush();

        fund(pos.getId(), null).andExpect(status().isOk()).andExpect(jsonPath("$.amountGross").value(500.00));
    }

    @Test
    @DisplayName("cancelling a funded position before it is ordered reverses the funding")
    void cancelReversesFunding() throws Exception {
        paidWorks("2000.00");
        PurchasePositionEntity pos = accepted();
        fund(pos.getId(), null).andExpect(status().isOk());

        mockMvc.perform(post(POSITIONS + "/" + pos.getId() + "/transition")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"target\": \"CANCELLED\"}"))
                .andExpect(status().isOk());

        em.flush();
        em.clear();
        assertThat(fundingDao.findActiveByPositionId(pos.getId())).isEmpty();
        assertThat(fundingDao.sumActiveAmount(project.getId())).isEqualByComparingTo("0");
        PackageMaterialFundingEntity row = fundingDao.findAll().iterator().next();
        assertThat(row.getReversedAt()).isNotNull();
    }

    @Test
    @DisplayName("ordering a funded position sets the funding to the actual purchase total (gross)")
    void orderedUpdatesAmount() throws Exception {
        paidWorks("2000.00");
        PurchasePositionEntity pos = accepted();
        fund(pos.getId(), null).andExpect(status().isOk());
        PurchasePositionEntity managed = em.find(PurchasePositionEntity.class, pos.getId());
        managed.setActualPurchasePrice(new BigDecimal("85.00"));
        managed.setOrderedQuantity(new BigDecimal("3.000"));
        em.flush();

        lifecycle.transition(pos.getId(), PositionStatus.ORDERED, Actor.SYSTEM);

        em.flush();
        em.clear();
        // 85 net x 1.23 x 3 = 313.65
        assertThat(fundingDao.findActiveByPositionId(pos.getId()).orElseThrow().getAmountGross())
                .isEqualByComparingTo("313.65");
    }

    @Test
    @DisplayName("budget endpoint returns the figures; BUYER and FOREMAN get 403, an outside MANAGER 404")
    void budgetAndAccess() throws Exception {
        paidWorks("2000.00");
        UserEntity manager = memberUser("MANAGER", project);
        UserEntity buyer = memberUser("BUYER", project);
        UserEntity outsider = user("MANAGER");
        PurchasePositionEntity pos = accepted();

        mockMvc.perform(get("/api/projects/" + project.getId() + "/package-funding/budget").with(as(manager, "MANAGER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paidWorks").value(2000.00))
                .andExpect(jsonPath("$.approvedWorksRevenue").value(0))
                .andExpect(jsonPath("$.unallocated").value(2000.00))
                .andExpect(jsonPath("$.cap").value(1000.00))
                .andExpect(jsonPath("$.funded").value(0))
                .andExpect(jsonPath("$.remaining").value(1000.00));

        mockMvc.perform(get("/api/projects/" + project.getId() + "/package-funding/budget").with(as(buyer, "BUYER")))
                .andExpect(status().isForbidden());
        fund(pos.getId(), as(buyer, "BUYER")).andExpect(status().isForbidden());
        fund(pos.getId(), as(outsider, "MANAGER")).andExpect(status().isNotFound());
        assertThat(stored(pos).getStatus()).isEqualTo(PositionStatus.ACCEPTED);

        fund(pos.getId(), as(manager, "MANAGER")).andExpect(status().isOk());
    }
}
