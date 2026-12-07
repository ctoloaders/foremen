package com.foremen.controller.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.foremen.dao.model.ClientProformaEntity;
import com.foremen.dao.model.ClientProformaLineEntity;
import com.foremen.dao.model.ExternalOrderEntity;
import com.foremen.dao.model.ExternalOrderLineEntity;
import com.foremen.dao.model.MaterialSellerEntity;
import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectStatus;
import com.foremen.dao.model.PurchasePositionEntity;
import com.foremen.dao.model.PurchaseRequestEntity;
import com.foremen.dao.model.SourcingPath;
import com.foremen.dao.model.UserEntity;
import com.foremen.service.model.PurchaseRequestServiceModel;
import com.foremen.service.procurement.externalorder.ExternalOrderStatus;
import com.foremen.service.procurement.planner.PurchaseRequestListAssembler;
import com.foremen.service.procurement.proforma.ProformaStatus;

import jakarta.persistence.EntityManagerFactory;

/**
 * FOR-11-07b task 2.1 (R8.1, R21.1, R21.9): the request list and detail DTOs carry {@code proformaId},
 * {@code proformaNumber}, {@code managerName}, {@code toPurchaseCount} and, for ADMIN / MANAGER / BUYER only,
 * {@code saleLimitNet}, {@code plannedPurchaseNet}, {@code purchaseVat}, {@code saleNet}, {@code saleVat}.
 *
 * <p>Fixture position (from the base class): qty 5, planned purchase 80.00 (VAT 23 %), sale 100.00 (VAT 8 %),
 * so one position is sale net 500.00, sale VAT 40.00, planned purchase net 400.00, purchase VAT 92.00.
 *
 * <p>Repeatability: unique per-run data inside a rolled-back transaction.
 */
class PurchaseRequestListFieldsIntegrationTest extends ProcurementIntegrationTestBase {

    @Autowired
    private PurchaseRequestListAssembler assembler;
    @Autowired
    private EntityManagerFactory entityManagerFactory;

    private void clear() {
        em.flush();
        em.clear();
    }

    private ResultActions list(RequestPostProcessor caller, ProjectEntity project) throws Exception {
        return mockMvc.perform(get(REQUESTS).with(caller).param("size", "50")
                .param("query", "project.id==" + project.getId()));
    }

    private PurchaseRequestEntity requestWith(ProjectEntity project, int positions) {
        PurchaseRequestEntity r = request(project);
        for (int i = 0; i < positions; i++) {
            attach(position(project, SourcingPath.AGREED, PositionStatus.WITH_BUYER), r);
        }
        return r;
    }

    private void createdBy(PurchaseRequestEntity r, String value) {
        em.flush();
        em.createQuery("update PurchaseRequestEntity r set r.createdBy = :c where r.id = :id")
                .setParameter("c", value).setParameter("id", r.getId()).executeUpdate();
    }

    private ClientProformaEntity proforma(ProjectEntity project, ProformaStatus status,
                                          PurchasePositionEntity... positions) {
        ClientProformaEntity pf = new ClientProformaEntity();
        pf.setProject(project);
        pf.setNumber("PF/T/" + unique());
        pf.setStatus(status);
        em.persist(pf);
        int no = 1;
        for (PurchasePositionEntity p : positions) {
            ClientProformaLineEntity l = new ClientProformaLineEntity();
            l.setProforma(pf);
            l.setPosition(p);
            l.setLineNo(no++);
            l.setDescription("line");
            l.setQuantity(BigDecimal.ONE);
            l.setUnitName("pc");
            l.setUnitSaleNet(new BigDecimal("10.00"));
            l.setVatRatePercent(new BigDecimal("23"));
            l.setNet(new BigDecimal("10.00"));
            l.setVat(new BigDecimal("2.30"));
            l.setGross(new BigDecimal("12.30"));
            em.persist(l);
        }
        em.flush();
        return pf;
    }

    private void order(ProjectEntity project, ExternalOrderStatus status, PurchasePositionEntity position) {
        MaterialSellerEntity seller = new MaterialSellerEntity();
        seller.setCode("rl_seller_" + unique());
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

    private static List<PurchasePositionEntity> positionsOf(PurchaseRequestEntity r) {
        return new ArrayList<>(r.getPositions());
    }

    @Test
    @DisplayName("request without positions and without proforma: nulls, zero count, zero sums")
    void emptyRequest() throws Exception {
        ProjectEntity project = project(ProjectStatus.ACTIVE);
        PurchaseRequestEntity r = request(project);
        clear();
        list(adminCaller(), project)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(r.getId()))
                .andExpect(jsonPath("$.content[0].positionCount").value(0))
                .andExpect(jsonPath("$.content[0].proformaId").value(nullValue()))
                .andExpect(jsonPath("$.content[0].proformaNumber").value(nullValue()))
                .andExpect(jsonPath("$.content[0].managerName").value(nullValue()))
                .andExpect(jsonPath("$.content[0].createdDate").value(notNullValue()))
                .andExpect(jsonPath("$.content[0].toPurchaseCount").value(0))
                .andExpect(jsonPath("$.content[0].saleNet").value(0))
                .andExpect(jsonPath("$.content[0].purchaseVat").value(0));
    }

    @Test
    @DisplayName("one position, no proforma: to-purchase 1 and the money sums of one position")
    void onePositionNoProforma() throws Exception {
        ProjectEntity project = project(ProjectStatus.ACTIVE);
        requestWith(project, 1);
        clear();
        list(adminCaller(), project)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].proformaId").value(nullValue()))
                .andExpect(jsonPath("$.content[0].toPurchaseCount").value(1))
                .andExpect(jsonPath("$.content[0].saleLimitNet").value(500.00))
                .andExpect(jsonPath("$.content[0].saleNet").value(500.00))
                .andExpect(jsonPath("$.content[0].saleVat").value(40.00))
                .andExpect(jsonPath("$.content[0].plannedPurchaseNet").value(400.00))
                .andExpect(jsonPath("$.content[0].purchaseVat").value(92.00));
    }

    @Test
    @DisplayName("many positions: live order lines reduce to-purchase, a cancelled order does not; cancelled "
            + "positions are not counted; latest non-cancelled proforma wins")
    void manyPositionsWithProformaAndOrders() throws Exception {
        ProjectEntity project = project(ProjectStatus.ACTIVE);
        PurchaseRequestEntity r = requestWith(project, 4);
        List<PurchasePositionEntity> ps = positionsOf(r);
        PurchasePositionEntity cancelled = ps.get(3);
        cancelled.setStatus(PositionStatus.CANCELLED);
        ClientProformaEntity paid = proforma(project, ProformaStatus.PAID, ps.get(0), ps.get(1), ps.get(2));
        proforma(project, ProformaStatus.CANCELLED, ps.get(0));
        order(project, ExternalOrderStatus.SENT_FOR_PAYMENT, ps.get(0));
        order(project, ExternalOrderStatus.CANCELLED, ps.get(1));
        clear();
        list(adminCaller(), project)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].proformaId").value(paid.getId()))
                .andExpect(jsonPath("$.content[0].proformaNumber").value(paid.getNumber()))
                .andExpect(jsonPath("$.content[0].positionCount").value(4))
                .andExpect(jsonPath("$.content[0].toPurchaseCount").value(2))
                .andExpect(jsonPath("$.content[0].saleNet").value(1500.00))
                .andExpect(jsonPath("$.content[0].saleVat").value(120.00))
                .andExpect(jsonPath("$.content[0].plannedPurchaseNet").value(1200.00))
                .andExpect(jsonPath("$.content[0].purchaseVat").value(276.00));
    }

    @Test
    @DisplayName("managerName resolves the request creator from a user id and from an e-mail")
    void managerName() throws Exception {
        ProjectEntity project = project(ProjectStatus.ACTIVE);
        UserEntity byId = user("MANAGER");
        UserEntity byEmail = user("MANAGER");
        PurchaseRequestEntity a = request(project);
        PurchaseRequestEntity b = request(project);
        createdBy(a, String.valueOf(byId.getId()));
        createdBy(b, byEmail.getEmail().toUpperCase());
        clear();
        String json = list(adminCaller(), project).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        assertThat(json).contains("\"id\":" + a.getId());
        mockMvc.perform(get(REQUESTS + "/" + a.getId()).with(adminCaller()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.managerName").value(byId.getName()))
                .andExpect(jsonPath("$.createdDate").value(notNullValue()));
        mockMvc.perform(get(REQUESTS + "/" + b.getId()).with(adminCaller()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.managerName").value(byEmail.getName()));
    }

    @Test
    @DisplayName("money fields: visible to MANAGER and BUYER, null for FOREMAN; the other new fields stay")
    void privilegedVersusNot() throws Exception {
        ProjectEntity project = project(ProjectStatus.ACTIVE);
        PurchaseRequestEntity r = requestWith(project, 2);
        ClientProformaEntity pf = proforma(project, ProformaStatus.ISSUED, positionsOf(r).get(0));
        UserEntity manager = memberUser("MANAGER", project);
        UserEntity buyer = user("BUYER");
        UserEntity foreman = memberUser("FOREMAN", project);
        clear();
        for (var caller : List.of(as(manager, "MANAGER"), as(buyer, "BUYER"))) {
            list(caller, project).andExpect(status().isOk())
                    .andExpect(jsonPath("$.content[0].saleNet").value(1000.00))
                    .andExpect(jsonPath("$.content[0].saleLimitNet").value(1000.00))
                    .andExpect(jsonPath("$.content[0].saleVat").value(80.00))
                    .andExpect(jsonPath("$.content[0].plannedPurchaseNet").value(800.00))
                    .andExpect(jsonPath("$.content[0].purchaseVat").value(184.00));
        }
        list(as(foreman, "FOREMAN"), project).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].proformaId").value(pf.getId()))
                .andExpect(jsonPath("$.content[0].proformaNumber").value(pf.getNumber()))
                .andExpect(jsonPath("$.content[0].toPurchaseCount").value(2))
                .andExpect(jsonPath("$.content[0].saleNet").value(nullValue()))
                .andExpect(jsonPath("$.content[0].saleLimitNet").value(nullValue()))
                .andExpect(jsonPath("$.content[0].saleVat").value(nullValue()))
                .andExpect(jsonPath("$.content[0].plannedPurchaseNet").value(nullValue()))
                .andExpect(jsonPath("$.content[0].purchaseVat").value(nullValue()));
        mockMvc.perform(get(REQUESTS + "/" + r.getId()).with(as(foreman, "FOREMAN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.proformaId").value(pf.getId()))
                .andExpect(jsonPath("$.saleNet").value(nullValue()));
        mockMvc.perform(get(REQUESTS + "/" + r.getId()).with(as(manager, "MANAGER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.saleNet").value(1000.00));
        mockMvc.perform(get(REQUESTS + "/extended").with(as(manager, "MANAGER"))
                        .param("query", "project.id==" + project.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].purchaseVat").value(184.00));
    }

    @Test
    @DisplayName("compatibility: the existing fields keep their names and values")
    void existingFieldsUnchanged() throws Exception {
        ProjectEntity project = project(ProjectStatus.ACTIVE);
        UserEntity buyer = user("BUYER");
        PurchaseRequestEntity r = requestWith(project, 2);
        r.setAssignedBuyer(buyer);
        r.setNotes("note");
        r.setExpectedDeliveryDate(today().plusDays(9));
        clear();
        list(adminCaller(), project).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(r.getId()))
                .andExpect(jsonPath("$.content[0].projectId").value(project.getId()))
                .andExpect(jsonPath("$.content[0].referenceNumber").value(r.getReferenceNumber()))
                .andExpect(jsonPath("$.content[0].assignedBuyerId").value(buyer.getId()))
                .andExpect(jsonPath("$.content[0].assignedBuyerName").value(buyer.getName()))
                .andExpect(jsonPath("$.content[0].notes").value("note"))
                .andExpect(jsonPath("$.content[0].expectedDeliveryDate").value(today().plusDays(9).toString()))
                .andExpect(jsonPath("$.content[0].status").value("RELEASED"))
                .andExpect(jsonPath("$.content[0].overdue").value(false))
                .andExpect(jsonPath("$.content[0].positionCount").value(2));
        mockMvc.perform(get(REQUESTS + "/" + r.getId()).with(adminCaller()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.positionCount").value(2))
                .andExpect(jsonPath("$.assignedBuyerName").value(buyer.getName()))
                .andExpect(jsonPath("$.status").value("RELEASED"));
    }

    @Test
    @DisplayName("statement count of the assembler does not grow with the page size (20 vs 2 requests)")
    void batchedQueries() {
        ProjectEntity project = project(ProjectStatus.ACTIVE);
        List<PurchaseRequestServiceModel> many = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            PurchaseRequestEntity r = requestWith(project, 2);
            createdBy(r, String.valueOf(user("MANAGER").getId()));
            PurchaseRequestServiceModel m = new PurchaseRequestServiceModel();
            m.setId(r.getId());
            many.add(m);
        }
        em.flush();
        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);
        assembler.enrich(many); // warm-up
        long small = measure(stats, many.subList(0, 2));
        long large = measure(stats, many);
        assertThat(large).isEqualTo(small);
        assertThat(large).as("one statement per relation").isLessThanOrEqualTo(6);
    }

    private long measure(Statistics stats, List<PurchaseRequestServiceModel> models) {
        em.flush();
        em.clear();
        stats.clear();
        assembler.enrich(models);
        return stats.getPrepareStatementCount();
    }

    private RequestPostProcessor adminCaller() {
        return org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                .user("admin@foremen.com").roles("ADMIN");
    }
}
