package com.foremen.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.math.BigDecimal;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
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
import com.foremen.config.security.JwtTokenProvider;
import com.foremen.dao.MeasurementUnitDao;
import com.foremen.dao.OfferPackageDao;
import com.foremen.dao.WorkCategoryDao;
import com.foremen.dao.WorkItemDao;
import com.foremen.dao.WorkPriceDao;
import com.foremen.dao.CurrencyDao;
import com.foremen.dao.model.CurrencyEntity;
import com.foremen.dao.model.MeasurementUnitEntity;
import com.foremen.dao.model.OfferPackageEntity;
import com.foremen.dao.model.WorkCategoryEntity;
import com.foremen.dao.model.WorkItemEntity;
import com.foremen.dao.model.WorkPriceEntity;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * FOR-05-16 task 2.2: {@code GET/PUT /api/assortment/package-works} round trip, validation, the
 * {@code zl_m2} update and the audit entry. Fixtures carry a per-run id and are removed after each test.
 *
 * <p>Validates: Requirements 1.5, 2.5, 2.6, 6.2, 6.3
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@Testcontainers
@ActiveProfiles("integration-test")
class PackageWorksApiIntegrationTest {

    private static final String PATH = "/api/assortment/package-works";

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("foremen_test")
            .withUsername("test")
            .withPassword("test")
            .withUrlParam("stringtype", "unspecified");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "create-drop");
    }

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final String runId = UUID.randomUUID().toString().substring(0, 8).toUpperCase();

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JwtTokenProvider jwtTokenProvider;
    @Autowired
    private OfferPackageDao offerPackageDao;
    @Autowired
    private WorkCategoryDao workCategoryDao;
    @Autowired
    private WorkItemDao workItemDao;
    @Autowired
    private WorkPriceDao workPriceDao;
    @Autowired
    private MeasurementUnitDao measurementUnitDao;
    @Autowired
    private CurrencyDao currencyDao;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @PersistenceContext
    private EntityManager entityManager;

    private String token() {
        return jwtTokenProvider.generateAccessToken(999_999L, "ADMIN", "admin+" + runId + "@example.com");
    }

    @AfterEach
    void cleanUp() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            String p = "%" + runId + "%";
            entityManager.createQuery("delete from AuditLogEntity a where a.entityId in "
                    + "(select op.id from OfferPackageEntity op where op.code like :p) "
                    + "and a.entityClass = 'OfferPackageEntity'").setParameter("p", p).executeUpdate();
            entityManager.createQuery("delete from PackageWorkVolumeEntity v where v.offerPackage.code like :p")
                    .setParameter("p", p).executeUpdate();
            entityManager.createQuery("delete from WorkPriceEntity wp where wp.workItem.id in (select wi.id from WorkItemEntity wi "
                            + "where wi.workCategory.code like :p)")
                    .setParameter("p", p).executeUpdate();
            entityManager.createQuery("delete from WorkItemEntity wi where wi.workCategory.id in "
                            + "(select wc.id from WorkCategoryEntity wc where wc.code like :p)")
                    .setParameter("p", p).executeUpdate();
            entityManager.createQuery("delete from WorkCategoryEntity wc where wc.code like :p")
                    .setParameter("p", p).executeUpdate();
            entityManager.createQuery("delete from OfferPackageEntity op where op.code like :p")
                    .setParameter("p", p).executeUpdate();
            entityManager.createQuery("delete from MeasurementUnitEntity mu where mu.code like :p")
                    .setParameter("p", p).executeUpdate();
        });
    }

    @Test
    @DisplayName("PUT saves volumes, recalculates zl_m2, audits; GET returns the grid; invalid volumes are rejected")
    void roundTrip() throws Exception {
        OfferPackageEntity pkg = persistPackage();
        MeasurementUnitEntity unit = persistUnit();
        WorkCategoryEntity category = persistCategory();
        WorkItemEntity w1 = persistWork("W1", category, unit, "10.00");
        WorkItemEntity w2 = persistWork("W2", category, unit, "20.00");

        JsonNode initial = read(mockMvc.perform(get(PATH).header("Authorization", "Bearer " + token())).andReturn(), 200);
        JsonNode column = column(initial, pkg.getId());
        assertThat(column.path("effectiveConstructionPercent").decimalValue()).isEqualByComparingTo("20");
        assertThat(column.path("effectiveDesignPricePerM2").decimalValue()).isEqualByComparingTo("50");
        JsonNode work1 = work(initial, w1.getId());
        assertThat(work1.path("unit").asText()).contains(runId);
        assertThat(work1.path("catalogPriceNet").decimalValue()).isEqualByComparingTo("10");
        assertThat(work1.path("volumes").has(String.valueOf(pkg.getId()))).isFalse();

        // 100 x 10 + 50.5 x 20 = 2010 -> /50 = 40.2 -> +20% = 8.04 -> +50 design -> 98.24
        JsonNode saved = save(
                "{\"volumes\":[{\"packageId\":" + pkg.getId() + ",\"workItemId\":" + w1.getId() + ",\"volume\":100},"
                        + "{\"packageId\":" + pkg.getId() + ",\"workItemId\":" + w2.getId() + ",\"volume\":50.5}]}");
        JsonNode prices = column(saved, pkg.getId()).path("prices");
        assertThat(prices.path("worksNet").decimalValue()).isEqualByComparingTo("2010.00");
        assertThat(prices.path("pricePerM2").decimalValue()).isEqualByComparingTo("98.24");
        assertThat(work(saved, w2.getId()).path("volumes").path(String.valueOf(pkg.getId())).decimalValue())
                .isEqualByComparingTo("50.5");
        assertThat(zlM2Of(pkg.getId())).isEqualByComparingTo("98.24");
        assertThat(auditCount(pkg.getId())).isEqualTo(1);

        // Invalid values are rejected and change nothing.
        assertThat(putStatus("{\"volumes\":[{\"packageId\":" + pkg.getId() + ",\"workItemId\":" + w1.getId()
                + ",\"volume\":-1}]}")).isEqualTo(400);
        assertThat(putStatus("{\"volumes\":[{\"packageId\":" + pkg.getId() + ",\"workItemId\":" + w1.getId()
                + ",\"volume\":1.2345}]}")).isEqualTo(400);
        assertThat(putStatus("{\"volumes\":[{\"packageId\":" + pkg.getId() + ",\"workItemId\":999999999"
                + ",\"volume\":1}]}")).isEqualTo(400);
        assertThat(zlM2Of(pkg.getId())).isEqualByComparingTo("98.24");

        // Delete one cell (null volume), override percent 10 and design 0: 100 x 10 = 1000 -> 20 + 2 + 0 = 22.00
        JsonNode second = save(
                "{\"volumes\":[{\"packageId\":" + pkg.getId() + ",\"workItemId\":" + w2.getId() + ",\"volume\":null}],"
                        + "\"packageOverrides\":[{\"packageId\":" + pkg.getId()
                        + ",\"constructionPercent\":10,\"designPricePerM2\":0}]}");
        assertThat(work(second, w2.getId()).path("volumes").has(String.valueOf(pkg.getId()))).isFalse();
        assertThat(column(second, pkg.getId()).path("prices").path("pricePerM2").decimalValue())
                .isEqualByComparingTo("22.00");
        assertThat(zlM2Of(pkg.getId())).isEqualByComparingTo("22.00");
        assertThat(auditCount(pkg.getId())).isEqualTo(2);

        // Clearing the overrides returns to the global defaults: 20 + 4 + 50 = 74.00
        JsonNode third = save("{\"packageOverrides\":[{\"packageId\":" + pkg.getId() + "}]}");
        assertThat(column(third, pkg.getId()).path("prices").path("pricePerM2").decimalValue())
                .isEqualByComparingTo("74.00");
    }

    @Test
    @DisplayName("Global defaults are editable, audited, used unless overridden; every active package gets zl_m2")
    void globalDefaultsAndAllPackagesRecalculated() throws Exception {
        OfferPackageEntity pkg = persistPackage();
        OfferPackageEntity other = persistPackage("PX_" + runId, 2);
        MeasurementUnitEntity unit = persistUnit();
        WorkItemEntity w = persistWork("W1", persistCategory(), unit, "10.00");
        JsonNode initial = read(mockMvc.perform(get(PATH).header("Authorization", "Bearer " + token())).andReturn(), 200);
        BigDecimal origPercent = initial.path("defaults").path("constructionPercent").decimalValue();
        BigDecimal origDesign = initial.path("defaults").path("designPricePerM2").decimalValue();
        try {
            // pkg: 100 x 10 / 50 = 20; defaults 10% -> 2; design 5 -> 27.00. other has no works -> 5.00.
            JsonNode saved = save("{\"volumes\":[{\"packageId\":" + pkg.getId() + ",\"workItemId\":" + w.getId()
                    + ",\"volume\":100}],\"defaults\":{\"constructionPercent\":10,\"designPricePerM2\":5}}");
            assertThat(saved.path("defaults").path("constructionPercent").decimalValue()).isEqualByComparingTo("10");
            assertThat(saved.path("defaults").path("designPricePerM2").decimalValue()).isEqualByComparingTo("5");
            assertThat(column(saved, pkg.getId()).path("prices").path("pricePerM2").decimalValue())
                    .isEqualByComparingTo("27.00");
            assertThat(zlM2Of(pkg.getId())).isEqualByComparingTo("27.00");
            assertThat(zlM2Of(other.getId())).isEqualByComparingTo("5.00");

            // The package override wins over the new default; the other package keeps following it.
            JsonNode overridden = save("{\"packageOverrides\":[{\"packageId\":" + pkg.getId()
                    + ",\"constructionPercent\":50}]}");
            JsonNode col = column(overridden, pkg.getId());
            assertThat(col.path("effectiveConstructionPercent").decimalValue()).isEqualByComparingTo("50");
            assertThat(col.path("effectiveDesignPricePerM2").decimalValue()).isEqualByComparingTo("5");
            assertThat(col.path("prices").path("pricePerM2").decimalValue()).isEqualByComparingTo("35.00");

            // Invalid defaults are rejected.
            assertThat(putStatus("{\"defaults\":{\"constructionPercent\":-1,\"designPricePerM2\":5}}")).isEqualTo(400);
            assertThat(putStatus("{\"defaults\":{\"designPricePerM2\":5}}")).isEqualTo(400);
        } finally {
            save("{\"defaults\":{\"constructionPercent\":" + origPercent.toPlainString()
                    + ",\"designPricePerM2\":" + origDesign.toPlainString() + "}}");
            new TransactionTemplate(transactionManager).executeWithoutResult(s -> entityManager.createQuery(
                    "delete from AuditLogEntity a where a.entityClass = 'PackageWorksDefaultsEntity'").executeUpdate());
        }
    }

    @Test
    @DisplayName("Audit keeps old and new snapshots; no-op saves write nothing; the last change per cell wins")
    void auditSnapshotsAndLastChangeWins() throws Exception {
        OfferPackageEntity pkg = persistPackage();
        WorkItemEntity w = persistWork("W1", persistCategory(), persistUnit(), "10.00");
        String cell = "{\"packageId\":" + pkg.getId() + ",\"workItemId\":" + w.getId() + ",\"volume\":";

        // 3 decimals and trailing zeros are valid; 7 then 1.234 on the same cell -> 1.234
        save("{\"volumes\":[" + cell + "7}," + cell + "1.2340}]}");
        assertThat(work(save("{}"), w.getId()).path("volumes").path(String.valueOf(pkg.getId())).decimalValue())
                .isEqualByComparingTo("1.234");
        assertThat(auditCount(pkg.getId())).isEqualTo(1);

        JsonNode audit = lastAudit(pkg.getId());
        assertThat(audit.path("before").path("volumes").size()).isZero();
        assertThat(audit.path("after").path("volumes").path(String.valueOf(w.getId())).asText()).isEqualTo("1.234");
        assertThat(audit.path("after").path("zlM2").asText()).isNotEqualTo(audit.path("before").path("zlM2").asText());

        // Saving the same value again changes nothing: no new audit entry.
        save("{\"volumes\":[" + cell + "1.234}]}");
        assertThat(auditCount(pkg.getId())).isEqualTo(1);
    }

    @Test
    @DisplayName("Unknown or missing identifiers are rejected and nothing is saved")
    void unknownIdentifiersRejected() throws Exception {
        OfferPackageEntity pkg = persistPackage();
        WorkItemEntity w = persistWork("W1", persistCategory(), persistUnit(), "10.00");

        assertThat(putStatus("{\"volumes\":[{\"packageId\":999999999,\"workItemId\":" + w.getId()
                + ",\"volume\":1}]}")).isEqualTo(400);
        assertThat(putStatus("{\"volumes\":[{\"workItemId\":" + w.getId() + ",\"volume\":1}]}")).isEqualTo(400);
        assertThat(putStatus("{\"packageOverrides\":[{\"packageId\":999999999,\"constructionPercent\":1}]}"))
                .isEqualTo(400);
        assertThat(putStatus("{\"packageOverrides\":[{\"packageId\":" + pkg.getId()
                + ",\"constructionPercent\":-5}]}")).isEqualTo(400);
        assertThat(putStatus("{\"packageOverrides\":[{\"packageId\":" + pkg.getId()
                + ",\"designPricePerM2\":-1}]}")).isEqualTo(400);

        JsonNode after = read(mockMvc.perform(get(PATH).header("Authorization", "Bearer " + token())).andReturn(), 200);
        assertThat(work(after, w.getId()).path("volumes").size()).isZero();
        assertThat(auditCount(pkg.getId())).isZero();
    }

    @Test
    @DisplayName("Without a token the endpoint is not reachable")
    void requiresAuthentication() throws Exception {
        int status = mockMvc.perform(get(PATH)).andReturn().getResponse().getStatus();
        assertThat(status).isIn(401, 403);
    }

    // --- helpers ---------------------------------------------------------------------------------

    private JsonNode save(String body) throws Exception {
        return read(mockMvc.perform(put(PATH).header("Authorization", "Bearer " + token())
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn(), 200);
    }

    private JsonNode read(MvcResult result, int expectedStatus) throws Exception {
        assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString())
                .isEqualTo(expectedStatus);
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private int putStatus(String body) throws Exception {
        return mockMvc.perform(put(PATH).header("Authorization", "Bearer " + token())
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse().getStatus();
    }

    private static JsonNode column(JsonNode response, Long packageId) {
        for (JsonNode c : response.path("packages")) {
            if (c.path("id").asLong() == packageId) {
                return c;
            }
        }
        throw new AssertionError("package column not found: " + packageId);
    }

    private static JsonNode work(JsonNode response, Long workItemId) {
        for (JsonNode g : response.path("groups")) {
            for (JsonNode w : g.path("works")) {
                if (w.path("workItemId").asLong() == workItemId) {
                    return w;
                }
            }
        }
        throw new AssertionError("work not found: " + workItemId);
    }

    private BigDecimal zlM2Of(Long packageId) {
        return new TransactionTemplate(transactionManager).execute(
                s -> offerPackageDao.findById(packageId).orElseThrow().getZlM2());
    }

    private long auditCount(Long packageId) {
        return new TransactionTemplate(transactionManager).execute(s -> entityManager.createQuery(
                        "select count(a) from AuditLogEntity a where a.entityClass = 'OfferPackageEntity' "
                                + "and a.entityId = :id and a.operation = 'UPDATE_PACKAGE_WORKS'", Long.class)
                .setParameter("id", packageId).getSingleResult());
    }

    private JsonNode lastAudit(Long packageId) throws Exception {
        Object[] row = new TransactionTemplate(transactionManager).execute(s -> entityManager.createQuery(
                        "select a.snapshotBefore, a.snapshotAfter from AuditLogEntity a "
                                + "where a.entityClass = 'OfferPackageEntity' and a.entityId = :id "
                                + "and a.operation = 'UPDATE_PACKAGE_WORKS' order by a.id desc", Object[].class)
                .setParameter("id", packageId).setMaxResults(1).getSingleResult());
        var node = objectMapper.createObjectNode();
        node.set("before", objectMapper.readTree((String) row[0]));
        node.set("after", objectMapper.readTree((String) row[1]));
        return node;
    }

    private OfferPackageEntity persistPackage() {
        return persistPackage("PW_" + runId, 1);
    }

    private OfferPackageEntity persistPackage(String code, int orderNo) {
        OfferPackageEntity p = new OfferPackageEntity();
        p.setCode(code);
        p.setOrderNo(orderNo);
        p.setNameRU("Пакет " + runId);
        p.setNamePL("Pakiet " + runId);
        p.setActive(true);
        return offerPackageDao.save(p);
    }

    private MeasurementUnitEntity persistUnit() {
        MeasurementUnitEntity u = new MeasurementUnitEntity();
        u.setCode("M2_" + runId);
        u.setNameRU("м2 " + runId);
        u.setNamePL("m2 " + runId);
        u.setActive(true);
        return measurementUnitDao.save(u);
    }

    private WorkCategoryEntity persistCategory() {
        WorkCategoryEntity c = new WorkCategoryEntity();
        c.setCode("PWCAT_" + runId);
        c.setOrderNo(1);
        c.setNameRU("Категория " + runId);
        c.setNamePL("Kategoria " + runId);
        c.setActive(true);
        return workCategoryDao.save(c);
    }

    private WorkItemEntity persistWork(String code, WorkCategoryEntity category, MeasurementUnitEntity unit,
            String price) {
        WorkItemEntity w = new WorkItemEntity();
        w.setWorkCategory(category);
        w.setUnit(unit);
        w.setNameRU("Работа " + code);
        w.setNamePL("Praca " + code);
        w.setCode(code + runId);
        w.setActive(true);
        w = workItemDao.save(w);
        CurrencyEntity currency = currencyDao.findByCode("PLN").orElseGet(() -> {
            CurrencyEntity c = new CurrencyEntity();
            c.setCode("PLN");
            c.setSymbol("zł");
            c.setNameRU("Злотый");
            c.setNamePL("Złoty");
            c.setActive(true);
            return currencyDao.save(c);
        });
        WorkPriceEntity wp = new WorkPriceEntity();
        wp.setWorkItem(w);
        wp.setCurrency(currency);
        wp.setNetPrice(new BigDecimal(price));
        workPriceDao.save(wp);
        return w;
    }
}
