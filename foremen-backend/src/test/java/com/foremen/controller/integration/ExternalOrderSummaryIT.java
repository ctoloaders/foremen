package com.foremen.controller.integration;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.foremen.dao.model.DeliveryMethod;
import com.foremen.dao.model.ExternalOrderEntity;
import com.foremen.dao.model.ExternalOrderLineEntity;
import com.foremen.dao.model.MaterialSellerEntity;
import com.foremen.dao.model.OperationEntity;
import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectStatus;
import com.foremen.dao.model.PurchasePositionEntity;
import com.foremen.dao.model.ResourceEntity;
import com.foremen.dao.model.ShipmentEntity;
import com.foremen.dao.model.ShipmentLineEntity;
import com.foremen.dao.model.ShipmentStatus;
import com.foremen.dao.model.SourcingPath;
import com.foremen.service.procurement.externalorder.ExternalOrderStatus;

/**
 * FOR-11-07b task 2.4 (R4.5, R21.4): {@code GET /api/external-orders/summary}.
 *
 * <p>Fixture (sale 100.00 per unit, purchase 4.00 per unit): PAID order 1 (two lines of 5, delivery 5.00, no
 * shipment), DRAFT order 2 (one line of 2, delivery 7.00), CANCELLED order 3 (ignored by the sums), PAID order 4
 * (one line of 5, delivery 0.00, on a shipment). Count 4; purchase 68.00, delivery 12.00, sale 1700.00; one paid
 * order without delivery.
 *
 * <p>Repeatability: unique per-run data inside a rolled-back transaction, scoped by {@code project.id}.
 */
class ExternalOrderSummaryIT extends ProcurementIntegrationTestBase {

    @BeforeEach
    void seedOrderMatrix() {
        OperationEntity read = operation("READ");
        ResourceEntity orders = resource("EXTERNAL_ORDERS");
        grant("BUYER", orders, read);
        grant("MANAGER", orders, read);
        grant("FINANCIER", orders, read);
        // test-only: a role with the READ grant but outside the money audience gets 403 from the audience check
        grant("FOREMAN", orders, read);
        em.flush();
        for (String code : List.of("BUYER", "MANAGER", "FINANCIER", "FOREMAN", "WORKER")) {
            permissionCache.invalidate(code);
        }
    }

    private ProjectEntity fixture() {
        ProjectEntity project = project(ProjectStatus.ACTIVE);
        MaterialSellerEntity seller = new MaterialSellerEntity();
        seller.setCode("os_seller_" + unique());
        seller.setNameRU("Продавец");
        seller.setNamePL("Sprzedawca");
        em.persist(seller);
        ExternalOrderEntity o1 = order(project, seller, ExternalOrderStatus.PAID, "5.00");
        line(o1, position(project, SourcingPath.AGREED, PositionStatus.ORDERED), "5");
        line(o1, position(project, SourcingPath.AGREED, PositionStatus.ORDERED), "5");
        ExternalOrderEntity o2 = order(project, seller, ExternalOrderStatus.DRAFT, "7.00");
        line(o2, position(project, SourcingPath.AGREED, PositionStatus.WITH_BUYER), "2");
        ExternalOrderEntity o3 = order(project, seller, ExternalOrderStatus.CANCELLED, "9.00");
        line(o3, position(project, SourcingPath.AGREED, PositionStatus.WITH_BUYER), "1");
        ExternalOrderEntity o4 = order(project, seller, ExternalOrderStatus.PAID, "0.00");
        PurchasePositionEntity shipped = position(project, SourcingPath.AGREED, PositionStatus.IN_DELIVERY);
        line(o4, shipped, "5");
        shipment(project, shipped);
        em.flush();
        return project;
    }

    private ExternalOrderEntity order(ProjectEntity project, MaterialSellerEntity seller,
                                      ExternalOrderStatus status, String delivery) {
        ExternalOrderEntity o = new ExternalOrderEntity();
        o.setProject(project);
        o.setSeller(seller);
        o.setStatus(status);
        o.setDeliveryCostNet(new BigDecimal(delivery));
        em.persist(o);
        return o;
    }

    private void line(ExternalOrderEntity o, PurchasePositionEntity p, String qty) {
        ExternalOrderLineEntity l = new ExternalOrderLineEntity();
        l.setExternalOrder(o);
        l.setPosition(p);
        l.setQuantity(new BigDecimal(qty));
        l.setUnitPurchaseNet(new BigDecimal("4.00"));
        l.setPurchaseVatRate(vat23);
        em.persist(l);
    }

    private void shipment(ProjectEntity project, PurchasePositionEntity p) {
        ShipmentEntity s = new ShipmentEntity();
        s.setProject(project);
        s.setDeliveryMethod(DeliveryMethod.PHONE_CONTACT);
        s.setStatus(ShipmentStatus.IN_TRANSIT);
        s.setShippedAt(OffsetDateTime.now(ZoneOffset.UTC));
        em.persist(s);
        ShipmentLineEntity l = new ShipmentLineEntity();
        l.setShipment(s);
        l.setPosition(p);
        l.setQuantity(BigDecimal.ONE);
        em.persist(l);
    }

    private ResultActions summary(RequestPostProcessor caller, ProjectEntity project, String... extra)
            throws Exception {
        em.flush();
        em.clear();
        MockHttpServletRequestBuilder request = get("/api/external-orders/summary").with(caller)
                .param("query", "project.id==" + project.getId());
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
    @DisplayName("ADMIN: count, purchase / delivery / sale sums without cancelled orders, paid without delivery")
    void values() throws Exception {
        ProjectEntity project = fixture();
        summary(admin(), project).andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(4))
                .andExpect(jsonPath("$.purchaseNet").value(68.00))
                .andExpect(jsonPath("$.deliveryNet").value(12.00))
                .andExpect(jsonPath("$.saleNet").value(1700.00))
                .andExpect(jsonPath("$.paidWithoutDelivery").value(1));
    }

    @Test
    @DisplayName("the status parameter narrows the set")
    void statusFilter() throws Exception {
        ProjectEntity project = fixture();
        summary(admin(), project, "status", "PAID").andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(2))
                .andExpect(jsonPath("$.purchaseNet").value(60.00))
                .andExpect(jsonPath("$.deliveryNet").value(5.00))
                .andExpect(jsonPath("$.saleNet").value(1500.00))
                .andExpect(jsonPath("$.paidWithoutDelivery").value(1));
        summary(admin(), project, "status", "DRAFT").andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(1))
                .andExpect(jsonPath("$.paidWithoutDelivery").value(0));
    }

    @Test
    @DisplayName("BUYER, MANAGER and FINANCIER see the money")
    void moneyAudience() throws Exception {
        ProjectEntity project = fixture();
        for (String role : List.of("BUYER", "MANAGER", "FINANCIER")) {
            summary(as(memberUser(role, project), role), project).andExpect(status().isOk())
                    .andExpect(jsonPath("$.purchaseNet").value(68.00))
                    .andExpect(jsonPath("$.saleNet").value(1700.00));
        }
    }

    @Test
    @DisplayName("outside the money audience (FOREMAN with a READ grant) the summary is 403, like the list")
    void outsideAudience() throws Exception {
        ProjectEntity project = fixture();
        summary(as(memberUser("FOREMAN", project), "FOREMAN"), project).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("ABAC: a role without EXTERNAL_ORDERS READ gets 403")
    void forbiddenWithoutRead() throws Exception {
        ProjectEntity project = fixture();
        summary(as(user("WORKER"), "WORKER"), project).andExpect(status().isForbidden());
    }
}
