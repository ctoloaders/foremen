package com.foremen.service.gdriveimport.script.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.foremen.dao.ScriptVersionDao;
import com.foremen.dao.model.ScriptVersionEntity;
import com.foremen.dao.model.ScriptVersionOrigin;
import com.foremen.dao.model.ScriptVersionStatus;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.script.ScriptCatalogSeeder;

import liquibase.Contexts;
import liquibase.Liquibase;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;

/**
 * FOR-05-04c task 2.1 - {@link ScriptCatalogService} against the real schema: the project's last successful
 * version comes from the latest terminal successful section row (design A4), {@code attemptOrder} puts it
 * first, and {@code recordAttempt} updates the counters together with the caller's transaction.
 *
 * <p>Repeatability: fresh container per run; versions are added above the group's current max version
 * number and the project is created per test.
 *
 * <p>Validates: Requirements 1.1, 2.1, 2.2, 2.4
 */
@SpringBootTest(properties = {"spring.liquibase.enabled=false", "spring.jpa.hibernate.ddl-auto=none"})
@ActiveProfiles("integration-test")
@Testcontainers
@Tag("Feature: FOR-05-04c-gdrive-import-scripts-and-section-actions, task 2.1: script catalog service")
class ScriptCatalogServiceIntegrationTest {

    private static final String CHANGELOG = "database_files/changelog.xml";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withUrlParam("stringtype", "unspecified");

    private static boolean migrated;

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) throws Exception {
        if (!POSTGRES.isRunning()) {
            POSTGRES.start();
        }
        applyMigrationsOnce();
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    private static synchronized void applyMigrationsOnce() throws Exception {
        if (migrated) {
            return;
        }
        try {
            runLiquibase();
        } catch (Exception first) {
            seedAdminUser();
            runLiquibase();
        }
        migrated = true;
    }

    private static Connection newConnection() throws Exception {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static void runLiquibase() throws Exception {
        try (Connection connection = newConnection()) {
            Database database = DatabaseFactory.getInstance()
                    .findCorrectDatabaseImplementation(new JdbcConnection(connection));
            try (Liquibase liquibase = new Liquibase(CHANGELOG, new ClassLoaderResourceAccessor(), database)) {
                liquibase.update(new Contexts());
            }
        }
    }

    private static void seedAdminUser() throws Exception {
        try (Connection c = newConnection(); Statement st = c.createStatement()) {
            try (ResultSet rs = st.executeQuery("SELECT id FROM roles WHERE code = 'ADMIN' LIMIT 1")) {
                if (!rs.next()) {
                    return;
                }
                long roleId = rs.getLong(1);
                st.execute("INSERT INTO users (name, email, role_id, active, locale, created_date, created_by) "
                        + "VALUES ('mig-admin', 'mig-admin@example.com', " + roleId + ", true, 'ru', NOW(), 'test')");
            }
        }
    }

    /** The startup seeder is not under test here; replacing it keeps this test independent of seed rows. */
    @MockitoBean private ScriptCatalogSeeder seeder;

    @Autowired private ScriptCatalogService service;
    @Autowired private ScriptVersionDao dao;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate tx;

    private final ParseGroup group = ParseGroup.DOSTAW;

    private ScriptVersionEntity version(ScriptVersionStatus status, int successCount) {
        Integer max = dao.findMaxVersionNo(group.code());
        ScriptVersionEntity v = new ScriptVersionEntity();
        v.setGroupCode(group.code());
        v.setVersionNo(max == null ? 1 : max + 1);
        v.setOrigin(ScriptVersionOrigin.AI);
        v.setStatus(status);
        v.setSource("# " + UUID.randomUUID());
        v.setSuccessCount(successCount);
        return dao.save(v);
    }

    private long newProject() {
        return jdbc.queryForObject("INSERT INTO projects (name, status, created_date, created_by) "
                + "VALUES (?, 'ACTIVE', NOW(), 'test') RETURNING id", Long.class, "p-" + UUID.randomUUID());
    }

    private long userId() {
        Long id = jdbc.query("SELECT id FROM users ORDER BY id LIMIT 1", rs -> rs.next() ? rs.getLong(1) : null);
        if (id != null) {
            return id;
        }
        Long roleId = jdbc.queryForObject("SELECT id FROM roles WHERE code = 'ADMIN' LIMIT 1", Long.class);
        return jdbc.queryForObject("INSERT INTO users (name, email, role_id, active, locale, created_date, "
                + "created_by) VALUES ('it', ?, ?, true, 'ru', NOW(), 'test') RETURNING id", Long.class,
                "it-" + UUID.randomUUID() + "@example.com", roleId);
    }

    private void sectionRow(long projectId, Long versionId, String status, LocalDateTime finishedAt) {
        long jobId = jdbc.queryForObject("INSERT INTO gdrive_import_jobs (project_id, created_by_id, file_id, status, "
                + "cancel_requested, created_date) VALUES (?, ?, 'f', 'COMPLETED', false, NOW()) RETURNING id",
                Long.class, projectId, userId());
        jdbc.update("INSERT INTO gdrive_import_sections (job_id, code, status, stage, done, succeeded, warned, "
                + "skipped, failed, finished_at, script_version_id, created_date) "
                + "VALUES (?, 'DELIVERIES', ?, ?, 0, 0, 0, 0, 0, ?, ?, NOW())",
                jobId, status, status, finishedAt, versionId);
    }

    @Test
    @DisplayName("last successful version is the latest COMPLETED/COMPLETED_WITH_WARNINGS row and is tried first")
    void lastSuccessfulVersionFirst() {
        ScriptVersionEntity popular = version(ScriptVersionStatus.ACTIVE, 1000);
        ScriptVersionEntity older = version(ScriptVersionStatus.ACTIVE, 0);
        ScriptVersionEntity used = version(ScriptVersionStatus.ACTIVE, 0);
        long projectId = newProject();
        LocalDateTime t = LocalDateTime.now().minusHours(1);
        sectionRow(projectId, older.getId(), "COMPLETED", t);
        sectionRow(projectId, used.getId(), "COMPLETED_WITH_WARNINGS", t.plusMinutes(1));
        sectionRow(projectId, popular.getId(), "FAILED", t.plusMinutes(2));

        assertThat(service.lastSuccessfulVersion(projectId, group)).map(ScriptVersionEntity::getId)
                .contains(used.getId());
        assertThat(service.lastSuccessfulVersion(newProject(), group)).isEmpty();

        List<Long> order = service.attemptOrder(group, projectId).stream().map(ScriptVersionEntity::getId).toList();
        assertThat(order.get(0)).isEqualTo(used.getId());
        assertThat(order.indexOf(popular.getId())).isLessThan(order.indexOf(older.getId()));
    }

    @Test
    @DisplayName("a last successful version that is no longer ACTIVE is not tried")
    void inactiveLastSuccessfulIsSkipped() {
        ScriptVersionEntity retired = version(ScriptVersionStatus.INACTIVE, 5);
        long projectId = newProject();
        sectionRow(projectId, retired.getId(), "COMPLETED", LocalDateTime.now());

        assertThat(service.attemptOrder(group, projectId)).extracting(ScriptVersionEntity::getId)
                .doesNotContain(retired.getId())
                .allSatisfy(id -> assertThat(dao.findById(id).orElseThrow().getStatus())
                        .isEqualTo(ScriptVersionStatus.ACTIVE));
    }

    @Test
    @DisplayName("recordAttempt updates count and timestamp, and rolls back with the caller")
    void recordAttempt() {
        ScriptVersionEntity v = version(ScriptVersionStatus.ACTIVE, 0);
        service.recordAttempt(v.getId(), true);
        service.recordAttempt(v.getId(), false);
        service.recordAttempt(v.getId(), false);
        ScriptVersionEntity after = dao.findById(v.getId()).orElseThrow();
        assertThat(after.getSuccessCount()).isEqualTo(1);
        assertThat(after.getFailureCount()).isEqualTo(2);
        assertThat(after.getLastSuccessAt()).isNotNull();
        assertThat(after.getLastFailureAt()).isNotNull();

        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
            service.recordAttempt(v.getId(), true);
            throw new IllegalStateException("caller outcome failed");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(dao.findById(v.getId()).orElseThrow().getSuccessCount()).isEqualTo(1);

        assertThatThrownBy(() -> service.recordAttempt(-1L, true)).isInstanceOf(IllegalArgumentException.class);
    }
}
