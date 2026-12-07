package com.foremen.controller.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;

import com.foremen.dao.model.GoodsReceiptEntity;
import com.foremen.dao.model.OperationEntity;
import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectStatus;
import com.foremen.dao.model.PurchasePositionEntity;
import com.foremen.dao.model.ReceiptKind;
import com.foremen.dao.model.ResourceEntity;
import com.foremen.dao.model.ShipmentEventEntity;
import com.foremen.dao.model.ShipmentSource;
import com.foremen.dao.model.ShipmentStatus;
import com.foremen.dao.model.SourcingPath;
import com.foremen.dao.model.UserEntity;

import tools.jackson.databind.ObjectMapper;

/**
 * FOR-11-07b task 2.7 (R16.1, R21.7) - {@code DELETE /api/shipments/{id}} over real security: a created shipment
 * without receipts and carrier events is removed and its positions return to {@code SUPPLIER_PAID}; a receipt row
 * or a carrier event answers 409 {@code error.shipment.notDeletable}; a role without DELETE gets 403.
 *
 * <p>Repeatability: per-run unique data inside the rolled-back transaction of the base class.
 */
class ShipmentDeleteIntegrationTest extends ProcurementIntegrationTestBase {

    private static final String SHIPMENTS = "/api/shipments";
    private static final String KEY = "error.shipment.notDeletable";

    @Autowired
    private ObjectMapper json;

    @BeforeEach
    void seedShipmentMatrix() {
        OperationEntity create = operation("CREATE");
        OperationEntity read = operation("READ");
        OperationEntity update = operation("UPDATE");
        OperationEntity delete = operation("DELETE");
        ResourceEntity shipments = resource("SHIPMENTS");
        grant("BUYER", shipments, create, read, update, delete);
        grant("MANAGER", shipments, read, update, delete);
        grant("FOREMAN", shipments, read);
        em.flush();
        for (String code : List.of("BUYER", "MANAGER", "FOREMAN")) {
            permissionCache.invalidate(code);
        }
    }

    private PurchasePositionEntity paid(ProjectEntity project) {
        PurchasePositionEntity p = position(project, SourcingPath.AGREED, PositionStatus.SUPPLIER_PAID);
        p.setOrderedQuantity(new BigDecimal("5.000"));
        em.flush();
        return p;
    }

    private Long createShipment(ProjectEntity project, PurchasePositionEntity p, UserEntity buyer) throws Exception {
        String payload = "{\"projectId\":" + project.getId() + ",\"deliveryMethod\":\"PHONE_CONTACT\","
                + "\"driverPhone\":\"+48 600 100 200\",\"driverName\":\"Jan\","
                + "\"lines\":[{\"positionId\":" + p.getId() + ",\"quantity\":2}]}";
        MockHttpServletResponse r = mockMvc.perform(post(SHIPMENTS).contentType(MediaType.APPLICATION_JSON)
                .content(payload).with(as(buyer, "BUYER"))).andReturn().getResponse();
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(201);
        return json.readTree(r.getContentAsString()).get("id").asLong();
    }

    private PositionStatus statusOf(PurchasePositionEntity p) {
        em.flush();
        em.refresh(p);
        return p.getStatus();
    }

    private long count(String table, Long shipmentId) {
        em.flush();
        return ((Number) em.createNativeQuery("select count(*) from " + table + " where shipment_id = :id")
                .setParameter("id", shipmentId).getSingleResult()).longValue();
    }

    @Test
    @DisplayName("a created shipment is deleted with its lines and events; positions go back to SUPPLIER_PAID")
    void deletesCreatedShipment() throws Exception {
        ProjectEntity project = project(ProjectStatus.ACTIVE);
        UserEntity buyer = memberUser("BUYER", project);
        PurchasePositionEntity p = paid(project);
        Long id = createShipment(project, p, buyer);
        assertThat(statusOf(p)).isEqualTo(PositionStatus.IN_DELIVERY);

        MockHttpServletResponse r = mockMvc.perform(delete(SHIPMENTS + "/" + id).with(as(buyer, "BUYER")))
                .andReturn().getResponse();

        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(204);
        assertThat(((Number) em.createNativeQuery("select count(*) from shipments where id = :id")
                .setParameter("id", id).getSingleResult()).longValue()).isZero();
        assertThat(count("shipment_lines", id)).isZero();
        assertThat(count("shipment_events", id)).isZero();
        assertThat(statusOf(p)).isEqualTo(PositionStatus.SUPPLIER_PAID);
        MockHttpServletResponse again = mockMvc.perform(delete(SHIPMENTS + "/" + id).with(as(buyer, "BUYER")))
                .andReturn().getResponse();
        assertThat(again.getStatus()).isEqualTo(404);
    }

    @Test
    @DisplayName("MANAGER holds DELETE through the matrix and can delete a created shipment")
    void managerDeletes() throws Exception {
        ProjectEntity project = project(ProjectStatus.ACTIVE);
        UserEntity buyer = memberUser("BUYER", project);
        UserEntity manager = memberUser("MANAGER", project);
        PurchasePositionEntity p = paid(project);
        Long id = createShipment(project, p, buyer);

        int status = mockMvc.perform(delete(SHIPMENTS + "/" + id).with(as(manager, "MANAGER")))
                .andReturn().getResponse().getStatus();

        assertThat(status).isEqualTo(204);
        assertThat(statusOf(p)).isEqualTo(PositionStatus.SUPPLIER_PAID);
    }

    @Test
    @DisplayName("a shipment with a receipt row answers 409 notDeletable and stays")
    void receiptBlocksDelete() throws Exception {
        ProjectEntity project = project(ProjectStatus.ACTIVE);
        UserEntity buyer = memberUser("BUYER", project);
        PurchasePositionEntity p = paid(project);
        Long id = createShipment(project, p, buyer);
        GoodsReceiptEntity receipt = new GoodsReceiptEntity();
        receipt.setProject(project);
        receipt.setPosition(p);
        receipt.setShipment(em.getReference(com.foremen.dao.model.ShipmentEntity.class, id));
        receipt.setKind(ReceiptKind.ACCEPTED);
        receipt.setQuantity(new BigDecimal("1.000"));
        receipt.setOccurredAt(OffsetDateTime.now());
        receipt.setReceivedBy(buyer);
        receipt.setPartNo((short) 0);
        em.persist(receipt);
        em.flush();

        assertNotDeletable(id, buyer);
        assertThat(statusOf(p)).isEqualTo(PositionStatus.IN_DELIVERY);
    }

    @Test
    @DisplayName("a shipment with a carrier (TRACKING) event answers 409 notDeletable and stays")
    void carrierEventBlocksDelete() throws Exception {
        ProjectEntity project = project(ProjectStatus.ACTIVE);
        UserEntity buyer = memberUser("BUYER", project);
        PurchasePositionEntity p = paid(project);
        Long id = createShipment(project, p, buyer);
        ShipmentEventEntity event = new ShipmentEventEntity();
        event.setShipment(em.getReference(com.foremen.dao.model.ShipmentEntity.class, id));
        event.setStatus(ShipmentStatus.CREATED);
        event.setSource(ShipmentSource.TRACKING);
        event.setOccurredAt(OffsetDateTime.now());
        em.persist(event);
        em.flush();

        assertNotDeletable(id, buyer);
        assertThat(statusOf(p)).isEqualTo(PositionStatus.IN_DELIVERY);
    }

    @Test
    @DisplayName("a role without DELETE (FOREMAN) gets 403 and the shipment stays")
    void foremanForbidden() throws Exception {
        ProjectEntity project = project(ProjectStatus.ACTIVE);
        UserEntity buyer = memberUser("BUYER", project);
        UserEntity foreman = memberUser("FOREMAN", project);
        PurchasePositionEntity p = paid(project);
        Long id = createShipment(project, p, buyer);

        int status = mockMvc.perform(delete(SHIPMENTS + "/" + id).with(as(foreman, "FOREMAN")))
                .andReturn().getResponse().getStatus();

        assertThat(status).isEqualTo(403);
        assertThat(count("shipment_lines", id)).isEqualTo(1);
    }

    private void assertNotDeletable(Long id, UserEntity buyer) throws Exception {
        MockHttpServletResponse r = mockMvc.perform(delete(SHIPMENTS + "/" + id).with(as(buyer, "BUYER")))
                .andReturn().getResponse();
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(409);
        assertThat(r.getContentAsString()).contains(KEY).as("error key in body");
        assertThat(count("shipment_lines", id)).isEqualTo(1);
    }
}
