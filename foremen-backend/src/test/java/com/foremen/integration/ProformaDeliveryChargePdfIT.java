package com.foremen.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.foremen.dao.ClientProformaDao;
import com.foremen.dao.CompanyProfileDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.PurchasePositionDao;
import com.foremen.dao.RoleDao;
import com.foremen.dao.UserDao;
import com.foremen.dao.VatRateDao;
import com.foremen.dao.model.ClientProformaEntity;
import com.foremen.dao.model.CompanyProfileEntity;
import com.foremen.dao.model.FinishingMaterialEntity;
import com.foremen.dao.model.MaterialCategoryEntity;
import com.foremen.dao.model.MaterialEntity;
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
import com.foremen.exception.ForemenApiException;
import com.foremen.service.model.ClientProformaServiceExtendedModel;
import com.foremen.service.procurement.proforma.ClientProformaService;
import com.foremen.service.procurement.proforma.ProformaIssueService;
import com.foremen.service.procurement.proforma.ProformaPdfService;
import com.foremen.service.procurement.proforma.ProformaStatus;
import com.foremen.testsupport.MockMvcSecurityConfig;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * FOR-11-07 task 2.2 (R4.2, R13.1, R15.1): the proforma delivery charge end to end against the real schema
 * (changeset 397 included) in a Testcontainers PostgreSQL, with an in-memory object store for the PDF.
 * Covers the PDF line, the freeze at issue and the rejection of a negative charge.
 *
 * <p>Repeatability: a fresh container per run; every project, code and e-mail carries a per-run id and each
 * test builds its own project and positions.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.liquibase.enabled=false"
})
@Import({InMemoryImageStorageConfig.class, MockMvcSecurityConfig.class})
@ActiveProfiles("integration-test")
@Testcontainers
@Tag("Feature: FOR-11-07, task 2.2: proforma delivery charge")
class ProformaDeliveryChargePdfIT {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withUrlParam("stringtype", "unspecified");

    private static boolean migrated;

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) throws Exception {
        if (!POSTGRES.isRunning()) {
            POSTGRES.start();
        }
        synchronized (ProformaDeliveryChargePdfIT.class) {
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

    private static final String QTY = "5.000";
    private static final String SALE = "100.00";
    /** 5 x 100.00 net at 8 % VAT. */
    private static final BigDecimal POSITIONS_GROSS = new BigDecimal("540.00");
    /** 100.00 net at 23 % VAT. */
    private static final BigDecimal DELIVERY_GROSS = new BigDecimal("123.00");

    @Autowired private ClientProformaService proformaService;
    @Autowired private ProformaIssueService issueService;
    @Autowired private ProformaPdfService pdfService;
    @Autowired private ClientProformaDao proformaDao;
    @Autowired private CompanyProfileDao companyProfileDao;
    @Autowired private ProjectDao projectDao;
    @Autowired private PurchasePositionDao positionDao;
    @Autowired private RoleDao roleDao;
    @Autowired private UserDao userDao;
    @Autowired private VatRateDao vatRateDao;
    @Autowired private PlatformTransactionManager transactionManager;
    @PersistenceContext private EntityManager em;

    private final String runId = UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
    private int seq;

    private static FinishingMaterialEntity catalogMaterial;
    private static VatRateEntity vat23;
    private static VatRateEntity vat8;
    private static MeasurementUnitEntity unit;

    private UserEntity admin;

    @BeforeEach
    void setUp() {
        tx().executeWithoutResult(s -> {
            ensureCatalog();
            ensureCompanyProfile();
        });
        admin = tx().execute(s -> newAdmin());
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                admin.getId(), "n/a", List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void issuedPdfCarriesTheDeliveryLineAndTheTotalsIncludeIt() throws Exception {
        ProjectEntity project = newProject();
        PurchasePositionEntity position = newPosition(project);

        ClientProformaServiceExtendedModel draft = createDraft(project, new BigDecimal("100.00"), vat23.getId(),
                position);
        assertThat(draft.getTotalGross()).isEqualByComparingTo(POSITIONS_GROSS.add(DELIVERY_GROSS));

        ClientProformaServiceExtendedModel issued = issueService.issue(draft.getId(), "pl");

        ClientProformaEntity stored = loadProforma(issued.getId());
        assertThat(stored.getStatus()).isEqualTo(ProformaStatus.ISSUED);
        assertThat(stored.getTotalNet()).isEqualByComparingTo("600.00");
        assertThat(stored.getTotalVat()).isEqualByComparingTo("63.00");
        assertThat(stored.getTotalGross()).isEqualByComparingTo("663.00");
        String text = pdfText(stored);
        assertThat(text).contains("Dostawa").contains("123,00");
    }

    @Test
    void pdfHasNoDeliveryLineWithoutACharge() throws Exception {
        ProjectEntity project = newProject();
        ClientProformaServiceExtendedModel draft = createDraft(project, null, null, newPosition(project));

        ClientProformaServiceExtendedModel issued = issueService.issue(draft.getId(), "pl");

        ClientProformaEntity stored = loadProforma(issued.getId());
        assertThat(stored.getTotalGross()).isEqualByComparingTo(POSITIONS_GROSS);
        assertThat(pdfText(stored)).doesNotContain("Dostawa");
    }

    @Test
    void chargeIsFrozenAtIssueAndThePositionIsUntouched() throws Exception {
        ProjectEntity project = newProject();
        PurchasePositionEntity position = newPosition(project);
        ClientProformaServiceExtendedModel draft = createDraft(project, new BigDecimal("100.00"), vat23.getId(),
                position);
        Long id = issueService.issue(draft.getId(), "pl").getId();
        ClientProformaEntity issued = loadProforma(id);
        byte[] pdfBefore = pdfService.read(issued);

        ClientProformaServiceExtendedModel change = new ClientProformaServiceExtendedModel();
        change.setDeliveryNet(new BigDecimal("999.00"));
        change.setDeliveryVatRateId(vat8.getId());
        assertThatThrownBy(() -> proformaService.update(id, change))
                .isInstanceOf(ForemenApiException.class)
                .hasFieldOrPropertyWithValue("messageCode", "error.proforma.notDraft");

        ClientProformaEntity after = loadProforma(id);
        assertThat(after.getDeliveryNet()).isEqualByComparingTo("100.00");
        assertThat(after.getDeliveryVatRate().getId()).isEqualTo(vat23.getId());
        assertThat(after.getTotalGross()).isEqualByComparingTo(issued.getTotalGross());
        assertThat(pdfService.read(after)).isEqualTo(pdfBefore);
        PurchasePositionEntity reloaded = positionDao.findById(position.getId()).orElseThrow();
        assertThat(reloaded.getSalePrice()).isEqualByComparingTo(SALE);
        assertThat(reloaded.getDeliveryCostShare()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    void negativeChargeIsRejectedOnCreateAndOnDraftUpdate() {
        ProjectEntity project = newProject();
        PurchasePositionEntity position = newPosition(project);

        assertThatThrownBy(() -> createDraft(project, new BigDecimal("-0.01"), vat23.getId(), position))
                .isInstanceOf(ForemenApiException.class)
                .hasFieldOrPropertyWithValue("messageCode", "error.proforma.deliveryNegative");

        ClientProformaServiceExtendedModel draft = createDraft(project, new BigDecimal("10.00"), vat23.getId(),
                position);
        ClientProformaServiceExtendedModel change = new ClientProformaServiceExtendedModel();
        change.setDeliveryNet(new BigDecimal("-5.00"));
        assertThatThrownBy(() -> proformaService.update(draft.getId(), change))
                .isInstanceOf(ForemenApiException.class)
                .hasFieldOrPropertyWithValue("messageCode", "error.proforma.deliveryNegative");
        assertThat(loadProforma(draft.getId()).getDeliveryNet()).isEqualByComparingTo("10.00");
    }

    // --- helpers ---

    private String pdfText(ClientProformaEntity proforma) throws IOException {
        try (PDDocument doc = PDDocument.load(pdfService.read(proforma))) {
            return new PDFTextStripper().getText(doc);
        }
    }

    private ClientProformaServiceExtendedModel createDraft(ProjectEntity project, BigDecimal deliveryNet,
                                                           Long vatRateId, PurchasePositionEntity... positions) {
        ClientProformaServiceExtendedModel m = new ClientProformaServiceExtendedModel();
        m.setProjectId(project.getId());
        m.setPositionIds(Arrays.stream(positions).map(PurchasePositionEntity::getId).toList());
        m.setDeliveryNet(deliveryNet);
        m.setDeliveryVatRateId(vatRateId);
        return proformaService.create(m);
    }

    private ClientProformaEntity loadProforma(Long id) {
        return tx().execute(s -> {
            ClientProformaEntity e = proformaDao.findById(id).orElseThrow();
            e.getTotalGross();
            if (e.getDeliveryVatRate() != null) {
                e.getDeliveryVatRate().getId();
            }
            return e;
        });
    }

    private ProjectEntity newProject() {
        return tx().execute(s -> {
            ProjectEntity project = new ProjectEntity();
            project.setName("FOR1107 " + runId + "-" + (++seq));
            project.setStatus(ProjectStatus.ACTIVE);
            return projectDao.save(project);
        });
    }

    private PurchasePositionEntity newPosition(ProjectEntity project) {
        return tx().execute(s -> {
            PurchasePositionEntity pos = new PurchasePositionEntity();
            pos.setProject(project);
            pos.setKind(PositionKind.FINISHING);
            pos.setSourcingPath(SourcingPath.AGREED);
            pos.setStatus(PositionStatus.ACCEPTED);
            pos.setPlannedMaterial(catalogMaterial);
            pos.setQuantity(new BigDecimal(QTY));
            pos.setUnit(unit);
            pos.setPlannedPurchasePrice(new BigDecimal("80.00"));
            pos.setSalePrice(new BigDecimal(SALE));
            pos.setPurchaseVatRate(vat23);
            pos.setSaleVatRate(vat8);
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
        if (catalogMaterial != null) {
            return;
        }
        String u = runId;
        MaterialCategoryEntity category = new MaterialCategoryEntity();
        category.setCode("f1107_cat_" + u);
        category.setNameRU("Категория");
        category.setNamePL("Kategoria");
        category.setActive(true);
        em.persist(category);
        MaterialEntity material = new MaterialEntity();
        material.setCode("f1107_mat_" + u);
        material.setNameRU("Пол");
        material.setNamePL("Podłoga");
        material.setActive(true);
        em.persist(material);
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
        vat23 = vat("23");
        vat8 = vat("8");
        FinishingMaterialEntity m = new FinishingMaterialEntity();
        m.setCategory(category);
        m.setMaterial(material);
        m.setType(type);
        m.setUnit(unit);
        m.setPackages(new HashSet<>(Set.of(pkg)));
        m.setModel("Model " + u);
        m.setRetailNet(new BigDecimal("10.00"));
        m.setCostNet(BigDecimal.ZERO);
        m.setActive(true);
        em.persist(m);
        em.flush();
        catalogMaterial = m;
    }

    private VatRateEntity vat(String rate) {
        for (VatRateEntity existing : vatRateDao.findAll()) {
            if (existing.isActive() && existing.getRate() != null
                    && existing.getRate().compareTo(new BigDecimal(rate)) == 0) {
                return existing;
            }
        }
        VatRateEntity v = new VatRateEntity();
        v.setCode("f1107_vat_" + rate + "_" + runId);
        v.setRate(new BigDecimal(rate));
        v.setNameRU(rate + "%");
        v.setNamePL(rate + "%");
        v.setActive(true);
        em.persist(v);
        return v;
    }

    private void ensureCompanyProfile() {
        if (companyProfileDao.count() > 0) {
            CompanyProfileEntity existing = companyProfileDao.findAll().iterator().next();
            if (existing.getBankAccount() != null && !existing.getBankAccount().isBlank()) {
                return;
            }
            existing.setFullName("Foremen Test Sp. z o.o.");
            existing.setRegisteredAddress("ul. Testowa 1, Warszawa");
            existing.setNip("5252525252");
            existing.setBankAccount("PL61109010140000071219812874");
            companyProfileDao.save(existing);
            return;
        }
        CompanyProfileEntity p = new CompanyProfileEntity();
        p.setFullName("Foremen Test Sp. z o.o.");
        p.setRegisteredAddress("ul. Testowa 1, Warszawa");
        p.setNip("5252525252");
        p.setBankAccount("PL61109010140000071219812874");
        companyProfileDao.save(p);
    }

    private TransactionTemplate tx() {
        return new TransactionTemplate(transactionManager);
    }
}
