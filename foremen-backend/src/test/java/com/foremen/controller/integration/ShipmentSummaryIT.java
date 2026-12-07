package com.foremen.controller.integration;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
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
import com.foremen.dao.model.OperationEntity;
import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectStatus;
import com.foremen.dao.model.ResourceEntity;
import com.foremen.dao.model.ShipmentEntity;
import com.foremen.dao.model.ShipmentLineEntity;
import com.foremen.dao.model.ShipmentStatus;
import com.foremen.dao.model.SourcingPath;

/**
 * FOR-11-07b task 2.4 (R4.6, R21.4): {@code GET /api/shipments/summary}.
 *
 * <p>Fixture (7 shipments): IN_TRANSIT on time, IN_TRANSIT past its ETA, OUT_FOR_DELIVERY, CREATED, DELIVERED
 * with a position still IN_DELIVERY, DELIVERED with a RECEIVED position, CANCELLED with a past ETA. Expected:
 * inTransit 3, delayed 2 (the late IN_TRANSIT and the late CREATED), awaiting 1, total 7.
 *
 * <p>Repeatability: unique per-run data inside a rolled-back transaction, scoped by {@code projectId}.
 */
class ShipmentSummaryIT extends ProcurementIntegrationTestBase {

    @BeforeEach
    void seedShipmentMatrix() {
        OperationEntity read = operation("READ");
        ResourceEntity shipments = resource("SHIPMENTS");
        grant("BUYER", shipments, read);
        grant("FOREMAN", shipments, read);
        em.flush();
        for (String code : List.of("BUYER", "FOREMAN", "WORKER")) {
            permissionCache.invalidate(code);
        }
    }

    private ProjectEntity fixture() {
        ProjectEntity project = project(ProjectStatus.ACTIVE);
        LocalDate today = LocalDate.now();
        shipment(project, ShipmentStatus.IN_TRANSIT, today.plusDays(3), PositionStatus.IN_DELIVERY);
        shipment(project, ShipmentStatus.IN_TRANSIT, today.minusDays(4), PositionStatus.IN_DELIVERY);
        shipment(project, ShipmentStatus.OUT_FOR_DELIVERY, today.plusDays(1), PositionStatus.IN_DELIVERY);
        shipment(project, ShipmentStatus.CREATED, today.minusDays(2), PositionStatus.SUPPLIER_PAID);
        shipment(project, ShipmentStatus.DELIVERED, today.minusDays(1), PositionStatus.IN_DELIVERY);
        shipment(project, ShipmentStatus.DELIVERED, today.minusDays(1), PositionStatus.RECEIVED);
        shipment(project, ShipmentStatus.CANCELLED, today.minusDays(9), PositionStatus.SUPPLIER_PAID);
        em.flush();
        return project;
    }

    private void shipment(ProjectEntity project, ShipmentStatus st, LocalDate eta, PositionStatus positionStatus) {
        ShipmentEntity s = new ShipmentEntity();
        s.setProject(project);
        s.setDeliveryMethod(DeliveryMethod.PHONE_CONTACT);
        s.setStatus(st);
        s.setEtaDate(eta);
        s.setShippedAt(OffsetDateTime.now(ZoneOffset.UTC));
        em.persist(s);
        ShipmentLineEntity l = new ShipmentLineEntity();
        l.setShipment(s);
        l.setPosition(position(project, SourcingPath.AGREED, positionStatus));
        l.setQuantity(BigDecimal.ONE);
        em.persist(l);
    }

    private ResultActions summary(RequestPostProcessor caller, ProjectEntity project, String... extra)
            throws Exception {
        em.flush();
        em.clear();
        MockHttpServletRequestBuilder request = get("/api/shipments/summary").with(caller)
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
    @DisplayName("ADMIN: in transit, delayed (active, ETA in the past), delivered awaiting acceptance, total")
    void values() throws Exception {
        ProjectEntity project = fixture();
        summary(admin(), project).andExpect(status().isOk())
                .andExpect(jsonPath("$.inTransit").value(3))
                .andExpect(jsonPath("$.delayed").value(2))
                .andExpect(jsonPath("$.deliveredAwaitingAcceptance").value(1))
                .andExpect(jsonPath("$.total").value(7));
    }

    @Test
    @DisplayName("the list filters narrow the counters (status, delayed)")
    void filters() throws Exception {
        ProjectEntity project = fixture();
        summary(admin(), project, "status", "IN_TRANSIT").andExpect(status().isOk())
                .andExpect(jsonPath("$.inTransit").value(2))
                .andExpect(jsonPath("$.delayed").value(1))
                .andExpect(jsonPath("$.total").value(2));
        summary(admin(), project, "delayed", "true").andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.deliveredAwaitingAcceptance").value(0));
    }

    @Test
    @DisplayName("scope: a member FOREMAN sees the project, a stranger sees zeros")
    void scope() throws Exception {
        ProjectEntity project = fixture();
        summary(as(memberUser("FOREMAN", project), "FOREMAN"), project).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(7));
        summary(as(user("FOREMAN"), "FOREMAN"), project).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
    }

    @Test
    @DisplayName("ABAC: a role without SHIPMENTS READ gets 403")
    void forbiddenWithoutRead() throws Exception {
        ProjectEntity project = fixture();
        summary(as(user("WORKER"), "WORKER"), project).andExpect(status().isForbidden());
    }
}
