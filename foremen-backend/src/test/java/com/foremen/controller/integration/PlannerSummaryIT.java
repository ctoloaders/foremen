package com.foremen.controller.integration;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.foremen.dao.model.DeliveryMethod;
import com.foremen.dao.model.ExternalOrderEntity;
import com.foremen.dao.model.ExternalOrderLineEntity;
import com.foremen.dao.model.MaterialSellerEntity;
import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectStatus;
import com.foremen.dao.model.PurchasePositionEntity;
import com.foremen.dao.model.ShipmentEntity;
import com.foremen.dao.model.ShipmentLineEntity;
import com.foremen.dao.model.ShipmentStatus;
import com.foremen.dao.model.SourcingPath;
import com.foremen.service.procurement.externalorder.ExternalOrderStatus;

/**
 * FOR-11-07b task 2.4 (R4.2, R5.2, R21.4): {@code GET /api/purchase-positions/planner/summary}.
 *
 * <p>Fixture (one project, 16 positions): slot 1, PLANNED 1, PROPOSED 1, ACCEPTED 2, IN_PROFORMA 1, WITH_BUYER
 * 1 (at buyer) + 1 (on a DRAFT order), ORDERED 2 (one of them an extra purchase), SUPPLIER_PAID 1, IN_DELIVERY 1
 * (in transit) + 1 (shipment in EXCEPTION), RECEIVED 1, PARTIALLY_RECEIVED 1, CANCELLED 1.
 *
 * <p>Repeatability: unique per-run data inside a rolled-back transaction, scoped by {@code projectId}.
 */
class PlannerSummaryIT extends ProcurementIntegrationTestBase {

    private static final String URL = POSITIONS + "/planner/summary";

    private ProjectEntity fixture() {
        ProjectEntity project = project(ProjectStatus.ACTIVE);
        position(project, null, SourcingPath.AGREED, PositionStatus.PLANNED); // slot (no material)
        position(project, SourcingPath.AGREED, PositionStatus.PLANNED);
        position(project, SourcingPath.AGREED, PositionStatus.PROPOSED);
        position(project, SourcingPath.AGREED, PositionStatus.ACCEPTED);
        position(project, SourcingPath.AGREED, PositionStatus.ACCEPTED);
        position(project, SourcingPath.AGREED, PositionStatus.IN_PROFORMA);
        position(project, SourcingPath.AGREED, PositionStatus.WITH_BUYER);
        PurchasePositionEntity forming = position(project, SourcingPath.AGREED, PositionStatus.WITH_BUYER);
        draftOrder(project, forming);
        position(project, SourcingPath.AGREED, PositionStatus.ORDERED);
        PurchasePositionEntity extra = position(project, SourcingPath.AGREED, PositionStatus.ORDERED);
        extra.setClientUnpaid(true);
        position(project, SourcingPath.AGREED, PositionStatus.SUPPLIER_PAID);
        position(project, SourcingPath.AGREED, PositionStatus.IN_DELIVERY);
        PurchasePositionEntity failing = position(project, SourcingPath.AGREED, PositionStatus.IN_DELIVERY);
        shipment(project, failing, ShipmentStatus.EXCEPTION);
        position(project, SourcingPath.AGREED, PositionStatus.RECEIVED);
        position(project, SourcingPath.AGREED, PositionStatus.PARTIALLY_RECEIVED);
        position(project, SourcingPath.AGREED, PositionStatus.CANCELLED);
        em.flush();
        return project;
    }

    private void draftOrder(ProjectEntity project, PurchasePositionEntity p) {
        MaterialSellerEntity seller = new MaterialSellerEntity();
        seller.setCode("ps_seller_" + unique());
        seller.setNameRU("Продавец");
        seller.setNamePL("Sprzedawca");
        em.persist(seller);
        ExternalOrderEntity o = new ExternalOrderEntity();
        o.setProject(project);
        o.setSeller(seller);
        o.setStatus(ExternalOrderStatus.DRAFT);
        em.persist(o);
        ExternalOrderLineEntity l = new ExternalOrderLineEntity();
        l.setExternalOrder(o);
        l.setPosition(p);
        l.setQuantity(BigDecimal.ONE);
        l.setUnitPurchaseNet(new BigDecimal("4.00"));
        l.setPurchaseVatRate(vat23);
        em.persist(l);
        em.flush();
    }

    private void shipment(ProjectEntity project, PurchasePositionEntity p, ShipmentStatus st) {
        ShipmentEntity s = new ShipmentEntity();
        s.setProject(project);
        s.setDeliveryMethod(DeliveryMethod.PHONE_CONTACT);
        s.setStatus(st);
        s.setShippedAt(OffsetDateTime.now(ZoneOffset.UTC));
        em.persist(s);
        ShipmentLineEntity l = new ShipmentLineEntity();
        l.setShipment(s);
        l.setPosition(p);
        l.setQuantity(BigDecimal.ONE);
        em.persist(l);
        em.flush();
    }

    private ResultActions summary(RequestPostProcessor caller, ProjectEntity project, String... extra)
            throws Exception {
        MockHttpServletRequestBuilder request = get(URL).with(caller)
                .param("projectId", String.valueOf(project.getId()));
        for (int i = 0; i + 1 < extra.length; i += 2) {
            request = request.param(extra[i], extra[i + 1]);
        }
        return mockMvc.perform(request);
    }

    private RequestPostProcessor admin() {
        return org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                .user("admin@foremen.com").roles("ADMIN");
    }

    @Test
    @DisplayName("ADMIN: stage counters, waiting for action (manager group incl. extra purchase), ready, delayed")
    void adminAllStages() throws Exception {
        ProjectEntity project = fixture();
        summary(admin(), project).andExpect(status().isOk())
                .andExpect(jsonPath("$.stageCounts.ALL").value(16))
                .andExpect(jsonPath("$.stageCounts.REQUIREMENT").value(1))
                .andExpect(jsonPath("$.stageCounts.APPROVAL").value(2))
                // bug-report R1 #3: only ready for a proforma (2 ACCEPTED); IN_PROFORMA is no longer in the set
                .andExpect(jsonPath("$.stageCounts.PROFORMA").value(2))
                .andExpect(jsonPath("$.stageCounts.PURCHASE").value(5))
                .andExpect(jsonPath("$.stageCounts.DELIVERY").value(2))
                .andExpect(jsonPath("$.stageCounts.RECEIPT").value(2))
                .andExpect(jsonPath("$.positions").value(16))
                // slot, PLANNED, PROPOSED, 2 ACCEPTED, IN_PROFORMA, in transit, delayed, partly received, extra
                .andExpect(jsonPath("$.waitingForAction").value(10))
                .andExpect(jsonPath("$.readyForProforma").value(2))
                .andExpect(jsonPath("$.delayed").value(1));
    }

    @Test
    @DisplayName("stage filter restricts the KPIs but not the stage counters")
    void stageRestrictsKpisOnly() throws Exception {
        ProjectEntity project = fixture();
        summary(admin(), project, "stage", "DELIVERY").andExpect(status().isOk())
                .andExpect(jsonPath("$.stageCounts.ALL").value(16))
                .andExpect(jsonPath("$.stageCounts.PROFORMA").value(2))
                .andExpect(jsonPath("$.positions").value(2))
                .andExpect(jsonPath("$.waitingForAction").value(2))
                .andExpect(jsonPath("$.readyForProforma").value(0))
                .andExpect(jsonPath("$.delayed").value(1));
        summary(admin(), project, "stage", "PROFORMA").andExpect(status().isOk())
                .andExpect(jsonPath("$.positions").value(2))
                .andExpect(jsonPath("$.readyForProforma").value(2))
                .andExpect(jsonPath("$.delayed").value(0));
    }

    @Test
    @DisplayName("other list filters narrow the counters (status filter)")
    void otherFiltersNarrow() throws Exception {
        ProjectEntity project = fixture();
        summary(admin(), project, "status", "ACCEPTED").andExpect(status().isOk())
                .andExpect(jsonPath("$.stageCounts.ALL").value(2))
                .andExpect(jsonPath("$.stageCounts.PROFORMA").value(2))
                .andExpect(jsonPath("$.stageCounts.PURCHASE").value(0));
    }

    @Test
    @DisplayName("BUYER sees the buyer-side actions; scope is company-wide")
    void buyerWaiting() throws Exception {
        ProjectEntity project = fixture();
        RequestPostProcessor buyer = as(user("BUYER"), "BUYER");
        summary(buyer, project).andExpect(status().isOk())
                .andExpect(jsonPath("$.stageCounts.ALL").value(16))
                // at buyer, supply forming, 2 ORDERED, SUPPLIER_PAID, in transit, delayed
                .andExpect(jsonPath("$.waitingForAction").value(7));
    }

    @Test
    @DisplayName("a non-member FOREMAN sees nothing of the project")
    void outOfScopeIsEmpty() throws Exception {
        ProjectEntity project = fixture();
        RequestPostProcessor foreman = as(user("FOREMAN"), "FOREMAN");
        summary(foreman, project).andExpect(status().isOk())
                .andExpect(jsonPath("$.stageCounts.ALL").value(0))
                .andExpect(jsonPath("$.positions").value(0));
    }

    @Test
    @DisplayName("ABAC: a role without PURCHASE_POSITIONS READ gets 403")
    void forbiddenWithoutRead() throws Exception {
        ProjectEntity project = fixture();
        summary(as(user("WORKER"), "WORKER"), project).andExpect(status().isForbidden());
    }
}
