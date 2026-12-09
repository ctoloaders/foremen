package com.foremen.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.foremen.dao.ExternalOrderLineDao;
import com.foremen.dao.MaterialSellerDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.PurchasePositionDao;
import com.foremen.dao.RoleDao;
import com.foremen.dao.UserDao;
import com.foremen.dao.VatRateDao;
import com.foremen.dao.model.ExternalOrderLineEntity;
import com.foremen.dao.model.FinishingMaterialEntity;
import com.foremen.dao.model.MaterialCategoryEntity;
import com.foremen.dao.model.MaterialEntity;
import com.foremen.dao.model.MaterialSellerEntity;
import com.foremen.dao.model.MaterialTypeEntity;
import com.foremen.dao.model.MeasurementUnitEntity;
import com.foremen.dao.model.OfferPackageEntity;
import com.foremen.dao.model.PositionKind;
import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectStatus;
import com.foremen.dao.model.PurchasePositionEntity;
import com.foremen.dao.model.SourcingPath;
import com.foremen.dao.model.UserEntity;
import com.foremen.dao.model.UserStatus;
import com.foremen.dao.model.VatRateEntity;
import com.foremen.testsupport.MockMvcSecurityConfig;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * FOR-11-07 task 2.6 (R13.3, R15.3): {@code POST /api/external-orders/from-positions} with the optional
 * {@code quantityByPosition} and {@code purchaseNetByPosition} maps, against the real schema in a
 * Testcontainers PostgreSQL.
 *
 * <p>Repeatability: a fresh container per run; every project, seller, position, e-mail and code carries a
 * per-run id, and each test builds its own project and positions.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.liquibase.enabled=false"
})
@AutoConfigureMockMvc
@Import({InMemoryImageStorageConfig.class, MockMvcSecurityConfig.class})
@ActiveProfiles("integration-test")
@Testcontainers
@Tag("Feature: FOR-11-07, task 2.6: quick-purchase maps")
class FromPositionsMapsIT {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withUrlParam("stringtype", "unspecified");

    private static boolean migrated;

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) throws Exception {
        if (!POSTGRES.isRunning()) {
            POSTGRES.start();
        }
        synchronized (FromPositionsMapsIT.class) {
            if (!migrated) {
                BankLedgerItSupport.migrate(POSTGRES);
                migrated = true;
            }
        }
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    private static final String URL = "/api/external-orders/from-positions";
    private static final String QTY = "5.000";

    @Autowired private MockMvc mockMvc;
    @Autowired private ProjectDao projectDao;
    @Autowired private MaterialSellerDao sellerDao;
    @Autowired private PurchasePositionDao positionDao;
    @Autowired private ExternalOrderLineDao lineDao;
    @Autowired private RoleDao roleDao;
    @Autowired private UserDao userDao;
    @Autowired private VatRateDao vatRateDao;
    @Autowired private PlatformTransactionManager transactionManager;
    @PersistenceContext private EntityManager em;

    private final ObjectMapper json = new ObjectMapper();
    private final String runId = UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
    private int seq;
    private FinishingMaterialEntity material;
    private MeasurementUnitEntity unit;
    private VatRateEntity vat23;
    private UserEntity admin;
    private ProjectEntity project;
    private MaterialSellerEntity seller;

    @BeforeEach
    void setUp() {
        tx().executeWithoutResult(s -> {
            ensureCatalog();
            admin = newAdmin();
            project = new ProjectEntity();
            project.setName("FOR1107 " + runId + "-" + (++seq));
            project.setStatus(ProjectStatus.ACTIVE);
            projectDao.save(project);
            seller = new MaterialSellerEntity();
            seller.setCode("FOR1107-" + runId + "-" + seq);
            seller.setNameRU("Продавец " + runId + seq);
            seller.setNamePL("Sprzedawca " + runId + seq);
            sellerDao.save(seller);
        });
    }

    @Test
    void mapsSetThePartialQuantityAndThePriceOfTheLine() throws Exception {
        PurchasePositionEntity p = position();

        MvcResult res = call(body(p, "{\"" + p.getId() + "\":2}", "{\"" + p.getId() + "\":70.00}"));

        assertThat(res.getResponse().getStatus()).as(res.getResponse().getContentAsString()).isEqualTo(200);
        List<ExternalOrderLineEntity> lines = linesOf(orderId(res));
        assertThat(lines).hasSize(1);
        assertThat(lines.get(0).getQuantity()).isEqualByComparingTo("2.000");
        assertThat(lines.get(0).getUnitPurchaseNet()).isEqualByComparingTo("70.00");
    }

    @Test
    void theRemainderCanBeBoughtAndAQuantityAboveItIsRefused() throws Exception {
        PurchasePositionEntity p = position();
        String id = String.valueOf(p.getId());

        assertThat(call(body(p, "{\"" + id + "\":2}", null)).getResponse().getStatus()).isEqualTo(200);

        MvcResult tooMuch = call(body(p, "{\"" + id + "\":3.5}", null));
        assertThat(tooMuch.getResponse().getStatus()).isEqualTo(409);
        assertThat(tooMuch.getResponse().getContentAsString()).contains("error.quickPurchase.quantityExceeds");

        MvcResult rest = call(body(p, "{\"" + id + "\":3}", null));
        assertThat(rest.getResponse().getStatus()).isEqualTo(200);
        assertThat(linesOf(orderId(rest)).get(0).getQuantity()).isEqualByComparingTo("3.000");

        MvcResult over = call(body(p, "{\"" + id + "\":0.001}", null));
        assertThat(over.getResponse().getStatus()).isEqualTo(409);
        assertThat(over.getResponse().getContentAsString()).contains("error.quickPurchase.quantityExceeds");
    }

    @Test
    void omittingTheMapsBuysTheWholePositionAtThePlannedPriceAsBefore() throws Exception {
        PurchasePositionEntity p = position();

        MvcResult res = call(body(p, null, null));

        assertThat(res.getResponse().getStatus()).as(res.getResponse().getContentAsString()).isEqualTo(200);
        List<ExternalOrderLineEntity> lines = linesOf(orderId(res));
        assertThat(lines).hasSize(1);
        assertThat(lines.get(0).getQuantity()).isEqualByComparingTo(QTY);
        assertThat(lines.get(0).getUnitPurchaseNet()).isEqualByComparingTo("80.00");

        // default behaviour unchanged: the position is on a live order now and is refused without the maps
        MvcResult again = call(body(p, null, null));
        assertThat(again.getResponse().getStatus()).isEqualTo(409);
        assertThat(again.getResponse().getContentAsString()).contains("error.externalOrder.position.notPurchasable");
    }

    // --- helpers ---

    private String body(PurchasePositionEntity p, String quantityMap, String netMap) {
        StringBuilder sb = new StringBuilder("{\"positionIds\":[").append(p.getId()).append("],\"sellerId\":")
                .append(seller.getId());
        if (quantityMap != null) {
            sb.append(",\"quantityByPosition\":").append(quantityMap);
        }
        if (netMap != null) {
            sb.append(",\"purchaseNetByPosition\":").append(netMap);
        }
        return sb.append('}').toString();
    }

    private MvcResult call(String body) throws Exception {
        return mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(body)
                        .with(SecurityMockMvcRequestPostProcessors.authentication(
                                new UsernamePasswordAuthenticationToken(admin.getId(), null,
                                        List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))))))
                .andReturn();
    }

    private Long orderId(MvcResult res) throws Exception {
        JsonNode node = json.readTree(res.getResponse().getContentAsString());
        return node.get("orders").get(0).get("id").asLong();
    }

    private List<ExternalOrderLineEntity> linesOf(Long orderId) {
        return tx().execute(s -> lineDao.findByExternalOrderId(orderId));
    }

    private PurchasePositionEntity position() {
        return tx().execute(s -> {
            PurchasePositionEntity pos = new PurchasePositionEntity();
            pos.setProject(project);
            pos.setKind(PositionKind.FINISHING);
            pos.setSourcingPath(SourcingPath.AGREED);
            pos.setStatus(PositionStatus.WITH_BUYER);
            // FOR-11-07b bug-report R8 #30: a position on an order must be in a purchase request
            com.foremen.dao.model.PurchaseRequestEntity request = new com.foremen.dao.model.PurchaseRequestEntity();
            request.setProject(project);
            em.persist(request);
            pos.setPurchaseRequest(request);
            pos.setPlannedMaterial(material);
            pos.setQuantity(new BigDecimal(QTY));
            pos.setUnit(unit);
            pos.setPlannedPurchasePrice(new BigDecimal("80.00"));
            pos.setSalePrice(new BigDecimal("100.00"));
            pos.setPurchaseVatRate(vat23);
            pos.setSaleVatRate(vat23);
            pos.setDeliveryCostShare(BigDecimal.ZERO);
            return positionDao.save(pos);
        });
    }

    private UserEntity newAdmin() {
        UserEntity u = new UserEntity();
        u.setName("F1107 admin " + runId);
        u.setEmail("f1107+admin-" + runId.toLowerCase(Locale.ROOT) + "@example.com");
        u.setRole(roleDao.findByCode("ADMIN").orElseThrow());
        u.setActive(true);
        u.setStatus(UserStatus.ACTIVE);
        u.setLocale(Locale.forLanguageTag("ru"));
        return userDao.save(u);
    }

    private void ensureCatalog() {
        String u = runId;
        MaterialCategoryEntity category = new MaterialCategoryEntity();
        category.setCode("f1107_cat_" + u);
        category.setNameRU("Категория");
        category.setNamePL("Kategoria");
        category.setActive(true);
        em.persist(category);
        MaterialEntity base = new MaterialEntity();
        base.setCode("f1107_mat_" + u);
        base.setNameRU("Пол");
        base.setNamePL("Podłoga");
        base.setActive(true);
        em.persist(base);
        MaterialTypeEntity type = new MaterialTypeEntity();
        type.setCode("f1107_type_" + u);
        type.setNameRU("Тип");
        type.setNamePL("Typ");
        type.setActive(true);
        em.persist(type);
        unit = new MeasurementUnitEntity();
        unit.setCode("f1107_unit_" + u);
        unit.setNameRU("м2");
        unit.setNamePL("m2");
        unit.setActive(true);
        em.persist(unit);
        OfferPackageEntity pkg = new OfferPackageEntity();
        pkg.setCode("f1107_pkg_" + u);
        pkg.setOrderNo(1);
        pkg.setNameRU("Пакет");
        pkg.setNamePL("Pakiet");
        pkg.setActive(true);
        em.persist(pkg);
        vat23 = java.util.stream.StreamSupport.stream(vatRateDao.findAll().spliterator(), false)
                .filter(v -> v.isActive() && v.getRate() != null && v.getRate().compareTo(new BigDecimal("23")) == 0)
                .findFirst().orElseGet(() -> {
                    VatRateEntity v = new VatRateEntity();
                    v.setCode("f1107_vat_" + u);
                    v.setRate(new BigDecimal("23"));
                    v.setNameRU("23%");
                    v.setNamePL("23%");
                    v.setActive(true);
                    em.persist(v);
                    return v;
                });
        FinishingMaterialEntity m = new FinishingMaterialEntity();
        m.setCategory(category);
        m.setMaterial(base);
        m.setType(type);
        m.setUnit(unit);
        m.setPackages(new HashSet<>(Set.of(pkg)));
        m.setModel("Model " + u);
        m.setRetailNet(new BigDecimal("10.00"));
        m.setCostNet(BigDecimal.ZERO);
        m.setActive(true);
        em.persist(m);
        em.flush();
        material = m;
    }

    private TransactionTemplate tx() {
        return new TransactionTemplate(transactionManager);
    }
}
