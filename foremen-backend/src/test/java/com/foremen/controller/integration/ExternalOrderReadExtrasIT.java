package com.foremen.controller.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import com.foremen.dao.model.ClientProformaEntity;
import com.foremen.dao.model.ClientProformaLineEntity;
import com.foremen.dao.model.DeliveryMethod;
import com.foremen.dao.model.ExternalOrderEntity;
import com.foremen.dao.model.ExternalOrderLineEntity;
import com.foremen.dao.model.FinishingMaterialEntity;
import com.foremen.dao.model.MaterialSellerEntity;
import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectStatus;
import com.foremen.dao.model.PurchasePositionEntity;
import com.foremen.dao.model.PurchaseRequestEntity;
import com.foremen.dao.model.ShipmentEntity;
import com.foremen.dao.model.ShipmentLineEntity;
import com.foremen.dao.model.ShipmentStatus;
import com.foremen.dao.model.SourcingPath;
import com.foremen.service.model.ExternalOrderServiceExtendedModel;
import com.foremen.service.model.ExternalOrderServiceModel;
import com.foremen.service.model.mapper.ExternalOrderServiceMapper;
import com.foremen.service.procurement.externalorder.ExternalOrderStatus;
import com.foremen.service.procurement.proforma.ProformaStatus;

import jakarta.persistence.EntityManagerFactory;

/**
 * FOR-11-07b task 2.2 (R9.1, R14.4, R21.2, R21.9): the supplies-tab fields of the external-order read model
 * (shipment, seller change, requests, extras, sale net, extras proforma), their money gate, the unchanged
 * old fields and the constant statement count per page.
 *
 * <p>Repeatability: unique per-run data inside a rolled-back transaction.
 */
class ExternalOrderReadExtrasIT extends ProcurementIntegrationTestBase {

    @Autowired
    private ExternalOrderServiceMapper mapper;
    @Autowired
    private EntityManagerFactory entityManagerFactory;

    private MaterialSellerEntity seller(String tag) {
        MaterialSellerEntity s = new MaterialSellerEntity();
        s.setCode("ro_" + tag + "_" + unique());
        s.setNameRU("Продавец " + tag);
        s.setNamePL("Sprzedawca " + tag);
        em.persist(s);
        em.flush();
        return s;
    }

    private FinishingMaterialEntity materialOf(ProjectEntity project, MaterialSellerEntity seller) {
        FinishingMaterialEntity m = material(project);
        m.setSeller(seller);
        em.flush();
        return m;
    }

    private ExternalOrderEntity order(ProjectEntity project, MaterialSellerEntity seller) {
        ExternalOrderEntity o = new ExternalOrderEntity();
        o.setProject(project);
        o.setSeller(seller);
        o.setStatus(ExternalOrderStatus.DRAFT);
        o.setDeliveryCostNet(new BigDecimal("5.00"));
        em.persist(o);
        em.flush();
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
        em.flush();
    }

    private ShipmentEntity shipment(ProjectEntity project, PurchasePositionEntity p, ShipmentStatus status,
                                    String tracking) {
        ShipmentEntity s = new ShipmentEntity();
        s.setProject(project);
        s.setDeliveryMethod(DeliveryMethod.PHONE_CONTACT);
        s.setStatus(status);
        s.setTrackingNumber(tracking);
        s.setShippedAt(OffsetDateTime.now(ZoneOffset.UTC));
        em.persist(s);
        ShipmentLineEntity l = new ShipmentLineEntity();
        l.setShipment(s);
        l.setPosition(p);
        l.setQuantity(BigDecimal.ONE);
        em.persist(l);
        em.flush();
        return s;
    }

    private ClientProformaEntity proformaOn(ProjectEntity project, PurchasePositionEntity p, ProformaStatus status) {
        ClientProformaEntity pf = new ClientProformaEntity();
        pf.setProject(project);
        pf.setNumber("PF-" + unique());
        pf.getPayment().setStatus(status.name());
        em.persist(pf);
        ClientProformaLineEntity l = new ClientProformaLineEntity();
        l.setProforma(pf);
        l.setPosition(p);
        l.setLineNo(1);
        l.setDescription("extra");
        l.setQuantity(new BigDecimal("1.000"));
        l.setUnitName("pcs");
        l.setUnitSaleNet(new BigDecimal("100.00"));
        l.setVatRatePercent(new BigDecimal("23.00"));
        l.setNet(new BigDecimal("100.00"));
        l.setVat(new BigDecimal("23.00"));
        l.setGross(new BigDecimal("123.00"));
        l.setActive(true);
        em.persist(l);
        em.flush();
        return pf;
    }

    private ExternalOrderServiceModel read(ExternalOrderEntity o) {
        em.flush();
        em.clear();
        return mapper.toServiceModels(List.of(em.find(ExternalOrderEntity.class, o.getId()))).get(0);
    }

    @Test
    @DisplayName("plain order: no shipment, no seller change, no extras, request and sale net filled")
    void plainOrder() {
        ProjectEntity project = project(ProjectStatus.ACTIVE);
        MaterialSellerEntity seller = seller("a");
        PurchasePositionEntity p = position(project, materialOf(project, seller), SourcingPath.AGREED,
                PositionStatus.WITH_BUYER);
        PurchaseRequestEntity request = request(project);
        attach(p, request);
        ExternalOrderEntity o = order(project, seller);
        line(o, p, "2.000");

        ExternalOrderServiceModel m = read(o);

        assertThat(m.getShipmentId()).isNull();
        assertThat(m.getShipmentNumber()).isNull();
        assertThat(m.isHasSellerChange()).isFalse();
        assertThat(m.getRequestIds()).containsExactly(request.getId());
        assertThat(m.getRequestNumbers()).containsExactly(request.getReferenceNumber());
        assertThat(m.getExtrasCount()).isZero();
        assertThat(m.getExtrasProformaId()).isNull();
        assertThat(m.getSaleNet()).isEqualByComparingTo("200.00"); // 2 x 100.00
        // compatibility: the pre-existing fields keep their values
        assertThat(m.getId()).isEqualTo(o.getId());
        assertThat(m.getSellerId()).isEqualTo(seller.getId());
        assertThat(m.getStatus()).isEqualTo(ExternalOrderStatus.DRAFT);
        assertThat(m.getLineCount()).isEqualTo(1);
        assertThat(m.getLinesNet()).isEqualByComparingTo("8.00");
        assertThat(m.getDeliveryCostNet()).isEqualByComparingTo("5.00");
        assertThat(m.getProjectId()).isEqualTo(project.getId());
    }

    @Test
    @DisplayName("seller change: order seller differs from the line's material seller")
    void sellerChange() {
        ProjectEntity project = project(ProjectStatus.ACTIVE);
        MaterialSellerEntity materialSeller = seller("m");
        MaterialSellerEntity orderSeller = seller("o");
        PurchasePositionEntity changed = position(project, materialOf(project, materialSeller), SourcingPath.AGREED,
                PositionStatus.WITH_BUYER);
        PurchasePositionEntity noSeller = position(project, materialOf(project, null), SourcingPath.AGREED,
                PositionStatus.WITH_BUYER);
        ExternalOrderEntity reassigned = order(project, orderSeller);
        line(reassigned, changed, "1.000");
        ExternalOrderEntity unknownBaseline = order(project, orderSeller);
        line(unknownBaseline, noSeller, "1.000");

        em.flush();
        em.clear();
        List<ExternalOrderServiceModel> models = mapper.toServiceModels(List.of(
                em.find(ExternalOrderEntity.class, reassigned.getId()),
                em.find(ExternalOrderEntity.class, unknownBaseline.getId())));

        assertThat(models.get(0).isHasSellerChange()).isTrue();
        assertThat(models.get(1).isHasSellerChange()).isFalse();
    }

    @Test
    @DisplayName("latest live shipment wins; a cancelled shipment is ignored")
    void shipmentFields() {
        ProjectEntity project = project(ProjectStatus.ACTIVE);
        MaterialSellerEntity seller = seller("s");
        PurchasePositionEntity p = position(project, materialOf(project, seller), SourcingPath.AGREED,
                PositionStatus.SUPPLIER_PAID);
        ExternalOrderEntity o = order(project, seller);
        line(o, p, "1.000");
        shipment(project, p, ShipmentStatus.CREATED, "TRK-OLD");
        ShipmentEntity latest = shipment(project, p, ShipmentStatus.CREATED, "TRK-NEW");
        shipment(project, p, ShipmentStatus.CANCELLED, "TRK-CANCELLED");

        ExternalOrderServiceModel m = read(o);

        assertThat(m.getShipmentId()).isEqualTo(latest.getId());
        assertThat(m.getShipmentNumber()).isEqualTo("TRK-NEW");
    }

    @Test
    @DisplayName("extras: count of added_by_buyer lines and the non-cancelled proforma holding them")
    void extras() {
        ProjectEntity project = project(ProjectStatus.ACTIVE);
        MaterialSellerEntity seller = seller("e");
        PurchasePositionEntity regular = position(project, materialOf(project, seller), SourcingPath.AGREED,
                PositionStatus.WITH_BUYER);
        PurchasePositionEntity extra = position(project, materialOf(project, seller), SourcingPath.AGREED,
                PositionStatus.WITH_BUYER);
        extra.setAddedByBuyer(true);
        em.flush();
        ExternalOrderEntity o = order(project, seller);
        line(o, regular, "1.000");
        line(o, extra, "1.000");
        proformaOn(project, extra, ProformaStatus.CANCELLED);
        ClientProformaEntity live = proformaOn(project, extra, ProformaStatus.ISSUED);

        ExternalOrderServiceModel m = read(o);

        assertThat(m.getExtrasCount()).isEqualTo(1);
        assertThat(m.getExtrasProformaId()).isEqualTo(live.getId());
    }

    @Test
    @DisplayName("sale net is null for a caller outside ADMIN, MANAGER, BUYER and FINANCIER")
    void saleNetMoneyGate() {
        ProjectEntity project = project(ProjectStatus.ACTIVE);
        MaterialSellerEntity seller = seller("g");
        PurchasePositionEntity p = position(project, materialOf(project, seller), SourcingPath.AGREED,
                PositionStatus.WITH_BUYER);
        ExternalOrderEntity o = order(project, seller);
        line(o, p, "1.000");
        var original = SecurityContextHolder.getContext().getAuthentication();
        try {
            for (String role : List.of("MANAGER", "BUYER", "FINANCIER")) {
                SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                        "u", "n", List.of(new SimpleGrantedAuthority("ROLE_" + role))));
                assertThat(read(o).getSaleNet()).as(role).isEqualByComparingTo("100.00");
            }
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                    "u", "n", List.of(new SimpleGrantedAuthority("ROLE_CLIENT"))));
            assertThat(read(o).getSaleNet()).isNull();
        } finally {
            SecurityContextHolder.getContext().setAuthentication(original);
        }
    }

    @Test
    @DisplayName("the extended model carries the same fields next to lines and documents")
    void extendedModel() {
        ProjectEntity project = project(ProjectStatus.ACTIVE);
        MaterialSellerEntity seller = seller("x");
        PurchasePositionEntity p = position(project, materialOf(project, seller), SourcingPath.AGREED,
                PositionStatus.SUPPLIER_PAID);
        ExternalOrderEntity o = order(project, seller);
        line(o, p, "3.000");
        shipment(project, p, ShipmentStatus.CREATED, "TRK-X");
        em.flush();
        em.clear();

        ExternalOrderServiceExtendedModel m = mapper.toServiceExtendedModel(
                em.find(ExternalOrderEntity.class, o.getId()));

        assertThat(m.getShipmentNumber()).isEqualTo("TRK-X");
        assertThat(m.getSaleNet()).isEqualByComparingTo("300.00");
        assertThat(m.getLines()).hasSize(1);
        assertThat(m.getLineCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("statement count of the page mapping does not grow with the page size")
    void statementCountIsConstant() {
        ProjectEntity project = project(ProjectStatus.ACTIVE);
        MaterialSellerEntity seller = seller("c");
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            PurchasePositionEntity p = position(project, materialOf(project, seller), SourcingPath.AGREED,
                    PositionStatus.WITH_BUYER);
            p.setAddedByBuyer(i % 2 == 0);
            ExternalOrderEntity o = order(project, seller);
            line(o, p, "1.000");
            shipment(project, p, ShipmentStatus.CREATED, "TRK-" + i);
            ids.add(o.getId());
        }
        em.flush();
        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);
        measure(stats, ids); // warm-up
        long small = measure(stats, ids.subList(0, 4));
        long large = measure(stats, ids);
        assertThat(large).isEqualTo(small);
    }

    private long measure(Statistics stats, List<Long> ids) {
        em.flush();
        em.clear();
        List<ExternalOrderEntity> entities = ids.stream().map(id -> em.find(ExternalOrderEntity.class, id)).toList();
        stats.clear();
        mapper.toServiceModels(entities);
        return stats.getPrepareStatementCount();
    }
}
