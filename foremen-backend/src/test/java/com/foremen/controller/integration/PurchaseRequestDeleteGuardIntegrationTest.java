package com.foremen.controller.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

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
 * FOR-11-07b task 2.6 (R16.1, R21.6): {@code DELETE /api/purchase-requests/{id}} is refused with 409
 * {@code error.purchaseRequest.hasLiveSupply} while a position sits on a non-cancelled external order;
 * otherwise the positions are unlinked (status untouched) and the request is deleted.
 *
 * <p>Repeatability: unique per-run data, rolled-back transaction.
 */
class PurchaseRequestDeleteGuardIntegrationTest extends ProcurementIntegrationTestBase {

    private void clear() {
        em.flush();
        em.clear();
    }

    private void line(ProjectEntity project, ExternalOrderStatus status, PurchasePositionEntity position) {
        MaterialSellerEntity seller = new MaterialSellerEntity();
        seller.setCode("dg_seller_" + unique());
        seller.setNameRU("Продавец");
        seller.setNamePL("Sprzedawca");
        em.persist(seller);
        ExternalOrderEntity o = new ExternalOrderEntity();
        o.setProject(project);
        o.setSeller(seller);
        o.setStatus(status);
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

    @Test
    @DisplayName("no live supply: request deleted, positions unlinked, status unchanged")
    void deletesAndUnlinks() throws Exception {
        ProjectEntity project = project(ProjectStatus.ACTIVE);
        PurchaseRequestEntity r = request(project);
        PurchasePositionEntity p1 = position(project, SourcingPath.AGREED, PositionStatus.ACCEPTED);
        PurchasePositionEntity p2 = position(project, SourcingPath.AGREED, PositionStatus.SUPPLIER_PAID);
        attach(p1, r);
        attach(p2, r);
        clear();
        mockMvc.perform(delete(REQUESTS + "/" + r.getId())).andExpect(status().is2xxSuccessful());
        clear();
        assertThat(em.find(PurchaseRequestEntity.class, r.getId())).isNull();
        PurchasePositionEntity a = em.find(PurchasePositionEntity.class, p1.getId());
        PurchasePositionEntity b = em.find(PurchasePositionEntity.class, p2.getId());
        assertThat(a.getPurchaseRequest()).isNull();
        assertThat(b.getPurchaseRequest()).isNull();
        assertThat(a.getStatus()).isEqualTo(PositionStatus.ACCEPTED);
        assertThat(b.getStatus()).isEqualTo(PositionStatus.SUPPLIER_PAID);
    }

    @Test
    @DisplayName("a position on a live external order -> 409, nothing changes")
    void liveSupplyBlocks() throws Exception {
        for (ExternalOrderStatus live : new ExternalOrderStatus[] {
                ExternalOrderStatus.DRAFT, ExternalOrderStatus.SENT_FOR_PAYMENT, ExternalOrderStatus.PAID}) {
            ProjectEntity project = project(ProjectStatus.ACTIVE);
            PurchaseRequestEntity r = request(project);
            PurchasePositionEntity free = position(project, SourcingPath.AGREED, PositionStatus.ACCEPTED);
            PurchasePositionEntity onOrder = position(project, SourcingPath.AGREED, PositionStatus.ACCEPTED);
            attach(free, r);
            attach(onOrder, r);
            line(project, live, onOrder);
            clear();
            mockMvc.perform(delete(REQUESTS + "/" + r.getId())).andExpect(status().isConflict());
            clear();
            assertThat(em.find(PurchaseRequestEntity.class, r.getId())).isNotNull();
            assertThat(em.find(PurchasePositionEntity.class, free.getId()).getPurchaseRequest()).isNotNull();
            assertThat(em.find(PurchasePositionEntity.class, onOrder.getId()).getPurchaseRequest()).isNotNull();
        }
    }

    @Test
    @DisplayName("a cancelled external order does not block the delete")
    void cancelledOrderDoesNotBlock() throws Exception {
        ProjectEntity project = project(ProjectStatus.ACTIVE);
        PurchaseRequestEntity r = request(project);
        PurchasePositionEntity p = position(project, SourcingPath.AGREED, PositionStatus.ACCEPTED);
        attach(p, r);
        line(project, ExternalOrderStatus.CANCELLED, p);
        clear();
        mockMvc.perform(delete(REQUESTS + "/" + r.getId())).andExpect(status().is2xxSuccessful());
        clear();
        assertThat(em.find(PurchaseRequestEntity.class, r.getId())).isNull();
        assertThat(em.find(PurchasePositionEntity.class, p.getId()).getPurchaseRequest()).isNull();
    }
}
