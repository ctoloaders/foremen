package com.foremen.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import liquibase.Contexts;
import liquibase.Liquibase;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;

/**
 * FOR-05-16 task 1.1: package works schema and seed migration (changeset 431), including an idempotent re-run.
 *
 * <p>Validates: Requirements 2.3, 3.4, 4.5, 5.1
 */
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Tag("Feature: FOR-05-16-package-works-table, task 1.1: schema and seed")
class PackageWorksSchemaMigrationIntegrationTest {

    private static final String CHANGELOG = "database_files/changelog.xml";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withUrlParam("stringtype", "unspecified");

    @BeforeAll
    void migrate() throws Exception {
        if (!POSTGRES.isRunning()) {
            POSTGRES.start();
        }
        try {
            runChangelog();
        } catch (Exception first) {
            // Changeset 160 needs an ADMIN user on an empty DB: seed one and resume.
            seedAdminUser();
            runChangelog();
        }
    }

    private static void runChangelog() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            Database database = DatabaseFactory.getInstance()
                    .findCorrectDatabaseImplementation(new JdbcConnection(connection));
            try (Liquibase liquibase = new Liquibase(CHANGELOG, new ClassLoaderResourceAccessor(), database)) {
                liquibase.update(new Contexts());
            }
        }
    }

    private static void seedAdminUser() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             var stmt = connection.createStatement()) {
            long adminRoleId;
            try (ResultSet rs = stmt.executeQuery(
                    "SELECT COALESCE((SELECT id FROM roles WHERE code = 'ADMIN' LIMIT 1), 0)")) {
                rs.next();
                adminRoleId = rs.getLong(1);
            }
            if (adminRoleId == 0) {
                return;
            }
            stmt.executeUpdate(
                    "INSERT INTO users (name, email, role_id, active, locale, created_date, created_by) "
                            + "VALUES ('mig-admin', 'mig-admin@example.com', " + adminRoleId
                            + ", true, 'pl', NOW(), 'test')");
        }
    }

    @Test
    @DisplayName("431 creates the schema and seeds defaults, the package consumption type and material")
    void schemaAndSeed() throws Exception {
        // 432 (task 1.3): 162 seeded volumes (budget 47 / norm 57 / lux 58), 3 decimals, temp table dropped.
        assertThat(queryForLong("SELECT COUNT(*) FROM package_work_volumes")).isEqualTo(162L);
        for (Object[] row : new Object[][] {{"budget", 47L}, {"norm", 57L}, {"lux", 58L}}) {
            assertThat(queryForLong("SELECT COUNT(*) FROM package_work_volumes v JOIN offer_packages p "
                    + "ON p.id = v.offer_package_id WHERE p.code = '" + row[0] + "'")).isEqualTo(row[1]);
        }
        assertThat(queryForLong("SELECT COUNT(*) FROM package_work_volumes v JOIN offer_packages p "
                + "ON p.id = v.offer_package_id JOIN work_items w ON w.id = v.work_item_id "
                + "WHERE w.code = '1.03' AND ((p.code = 'norm' AND v.volume = 0.548) "
                + "OR (p.code = 'lux' AND v.volume = 0.444))")).isEqualTo(2L);
        assertThat(queryForLong("SELECT COUNT(*) FROM information_schema.tables "
                + "WHERE table_name = 'tmp_package_works_seed'")).isZero();
        assertThat(queryForLong("SELECT COUNT(*) FROM information_schema.columns WHERE table_name = 'offer_packages' "
                + "AND column_name IN ('construction_materials_percent', 'design_price_per_m2')")).isEqualTo(2L);
        assertThat(queryForLong("SELECT COUNT(*) FROM package_works_defaults "
                + "WHERE construction_materials_percent = 20 AND design_price_per_m2 = 50")).isEqualTo(1L);
        assertThat(queryForLong("SELECT COUNT(*) FROM construction_material_types "
                + "WHERE code = 'PACKAGE_CONSUMPTION' AND package_consumption")).isEqualTo(1L);
        assertThat(queryForLong("SELECT COUNT(*) FROM construction_materials WHERE package_consumption"))
                .isEqualTo(1L);
    }

    @Test
    @DisplayName("re-running the changelog duplicates nothing")
    void reRunIsNoOp() throws Exception {
        runChangelog();
        assertThat(queryForLong("SELECT COUNT(*) FROM package_work_volumes")).isEqualTo(162L);
        assertThat(queryForLong("SELECT COUNT(*) FROM package_works_defaults")).isEqualTo(1L);
        assertThat(queryForLong("SELECT COUNT(*) FROM construction_materials WHERE package_consumption"))
                .isEqualTo(1L);
        assertThat(queryForLong("SELECT COUNT(*) FROM construction_material_types WHERE package_consumption"))
                .isEqualTo(1L);
    }

    private long queryForLong(String sql) throws Exception {
        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             var stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }
}
