package com.foremen.controller.integration;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.foremen.dao.model.ExternalOrderEntity;
import com.foremen.dao.model.ExternalOrderLineEntity;
import com.foremen.dao.model.MaterialSellerEntity;
import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectStatus;
import com.foremen.dao.model.PurchasePositionEntity;
import com.foremen.dao.model.PurchaseRequestEntity;
import com.foremen.dao.model.SourcingPath;
import com.foremen.service.procurement.externalorder.ExternalOrderStatus;

/**
 * FOR-11-07b task 2.4 (R4.4, R21.4): {@code GET /api/purchase-requests/summary}.
 *
 * <p>Fixture position: sale net 500.00 and planned purchase net 400.00 per position. Request 1 has three
 * positions (one cancelled, one on a live order line), request 2 has one position, so two requests, sale
 * 1500.00, purchase 1200.00, margin 20.00 %, two positions without supply.
 *
 * <p>Repeatability: unique per-run data inside a rolled-back transaction, scoped by {@code project.id}.
 */
class PurchaseRequestSummaryIT extends ProcurementIntegrationTestBase {

    private ProjectEntity fixture() {
        ProjectEntity project = project(ProjectStatus.ACTIVE);
        PurchaseRequestEntity r1 = request(project);
        PurchasePositionEntity a = position(project, SourcingPath.AGREED, PositionStatus.WITH_BUYER);
        PurchasePositionEntity b = position(project, SourcingPath.AGREED, PositionStatus.WITH_BUYER);
        PurchasePositionEntity cancelled = position(project, SourcingPath.AGREED, PositionStatus.CANCELLED);
        attach(a, r1);
        attach(b, r1);
        attach(cancelled, r1);
        PurchaseRequestEntity r2 = request(project);
        attach(position(project, SourcingPath.AGREED, PositionStatus.WITH_BUYER), r2);
        liveOrder(project, a);
        em.flush();
        return project;
    }

    private void liveOrder(ProjectEntity project, PurchasePositionEntity position) {
        MaterialSellerEntity seller = new MaterialSellerEntity();
        seller.setCode("rs_seller_" + unique());
        seller.setNameRU("Продавец");
        seller.setNamePL("Sprzedawca");
        em.persist(seller);
        ExternalOrderEntity o = new ExternalOrderEntity();
        o.setProject(project);
        o.setSeller(seller);
        o.setStatus(ExternalOrderStatus.SENT_FOR_PAYMENT);
        em.persist(o);
        ExternalOrderLineEntity l = new ExternalOrderLineEntity();
        l.setExternalOrder(o);
        l.setPosition(position);
        l.setQuantity(new BigDecimal("5"));
        l.setUnitPurchaseNet(new BigDecimal("4.00"));
        l.setPurchaseVatRate(vat23);
        em.persist(l);
        em.flush();
    }

    private ResultActions summary(RequestPostProcessor caller, ProjectEntity project) throws Exception {
        return mockMvc.perform(get(REQUESTS + "/summary").with(caller)
                .param("query", "project.id==" + project.getId()));
    }

    private RequestPostProcessor admin() {
        return org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                .user("admin@foremen.com").roles("ADMIN");
    }

    @Test
    @DisplayName("ADMIN: count, sale and planned purchase net, margin, positions without supply")
    void values() throws Exception {
        ProjectEntity project = fixture();
        em.flush();
        em.clear();
        summary(admin(), project).andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(2))
                .andExpect(jsonPath("$.saleNet").value(1500.00))
                .andExpect(jsonPath("$.plannedPurchaseNet").value(1200.00))
                .andExpect(jsonPath("$.marginPct").value(20.00))
                .andExpect(jsonPath("$.positionsWithoutSupply").value(2));
    }

    @Test
    @DisplayName("BUYER sees the money; FOREMAN member gets money null but the counts")
    void moneyGate() throws Exception {
        ProjectEntity project = fixture();
        RequestPostProcessor buyer = as(user("BUYER"), "BUYER");
        RequestPostProcessor foreman = as(memberUser("FOREMAN", project), "FOREMAN");
        em.flush();
        em.clear();
        summary(buyer, project).andExpect(status().isOk())
                .andExpect(jsonPath("$.saleNet").value(1500.00))
                .andExpect(jsonPath("$.positionsWithoutSupply").value(2));
        summary(foreman, project).andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(2))
                .andExpect(jsonPath("$.saleNet").value(nullValue()))
                .andExpect(jsonPath("$.plannedPurchaseNet").value(nullValue()))
                .andExpect(jsonPath("$.marginPct").value(nullValue()))
                .andExpect(jsonPath("$.positionsWithoutSupply").value(2));
    }

    @Test
    @DisplayName("project scope: a non-member FOREMAN sees an empty set")
    void scope() throws Exception {
        ProjectEntity project = fixture();
        RequestPostProcessor stranger = as(user("FOREMAN"), "FOREMAN");
        em.flush();
        em.clear();
        summary(stranger, project).andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(0))
                .andExpect(jsonPath("$.positionsWithoutSupply").value(0));
    }

    @Test
    @DisplayName("ABAC: a role without PURCHASE_REQUESTS READ gets 403")
    void forbidden() throws Exception {
        ProjectEntity project = fixture();
        summary(as(user("WORKER"), "WORKER"), project).andExpect(status().isForbidden());
    }
}
