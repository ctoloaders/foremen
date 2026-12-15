package com.foremen.integration;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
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
 * FOR-05-04c task 18.1 — migration test for changeset 422: the {@code gdrive_import_decisions} table with
 * its partial unique index, the five new nullable columns on {@code gdrive_import_jobs}, the rebuilt
 * {@code uq_gdrive_import_jobs_active_project} that includes {@code AWAITING_DECISION}, no ABAC resource
 * for the decisions table, and an idempotent re-run.
 *
 * <p>Validates: Requirements 24.6, 24.7, 24.8, 25.1, 27.6, 27.7
 */
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GdriveImportDecisionsMigrationIntegrationTest {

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
            updateAll();
        } catch (Exception first) {
            seedAdminUserIfPossible();
            updateAll();
        }
    }

    @Test
    @DisplayName("gdrive_import_decisions has the design G2 columns")
    void decisionsTableColumns() throws Exception {
        Map<String, String> cols = columns("gdrive_import_decisions");
        assertThat(cols).containsOnlyKeys("id", "job_id", "section_code", "decision_code", "unit", "status",
                "candidates", "details", "recommended_code", "chosen_code", "chosen_value", "resolved_by_id",
                "resolution_method", "created_at", "resolved_at");
        assertThat(cols.get("job_id")).isEqualTo("bigint|NO");
        assertThat(cols.get("section_code")).isEqualTo("character varying(40)|NO");
        assertThat(cols.get("decision_code")).isEqualTo("character varying(60)|NO");
        assertThat(cols.get("unit")).isEqualTo("character varying(10)|NO");
        assertThat(cols.get("status")).isEqualTo("character varying(20)|NO");
        assertThat(cols.get("candidates")).isEqualTo("jsonb|NO");
        assertThat(cols.get("details")).isEqualTo("jsonb|YES");
        assertThat(cols.get("recommended_code")).isEqualTo("character varying(60)|NO");
        assertThat(cols.get("chosen_code")).isEqualTo("character varying(60)|YES");
        assertThat(cols.get("chosen_value")).isEqualTo("numeric|YES");
        assertThat(cols.get("resolved_by_id")).isEqualTo("bigint|YES");
        assertThat(cols.get("resolution_method")).isEqualTo("character varying(10)|YES");
        assertThat(cols.get("created_at")).isEqualTo("timestamp with time zone|NO");
        assertThat(cols.get("resolved_at")).isEqualTo("timestamp with time zone|YES");
    }

    @Test
    @DisplayName("at most one PENDING decision per job and code (partial unique index)")
    void pendingIndexDefinition() throws Exception {
        String def = indexDef("gdrive_import_decisions", "uq_gdrive_import_decisions_pending");
        assertThat(def).startsWith("CREATE UNIQUE INDEX").contains("(job_id, decision_code)")
                .contains("'PENDING'");
    }

    @Test
    @DisplayName("gdrive_import_jobs gains the five nullable status/decision columns")
    void jobColumns() throws Exception {
        Map<String, String> cols = columns("gdrive_import_jobs");
        assertThat(cols.get("import_project_status")).isEqualTo("character varying(20)|YES");
        assertThat(cols.get("project_status_source")).isEqualTo("character varying(10)|YES");
        assertThat(cols.get("status_signals")).isEqualTo("jsonb|YES");
        assertThat(cols.get("import_reference_date")).isEqualTo("date|YES");
        assertThat(cols.get("decision_requested_at")).isEqualTo("timestamp with time zone|YES");
    }

    @Test
    @DisplayName("the one-active-job index includes AWAITING_DECISION")
    void activeProjectIndexIncludesAwaitingDecision() throws Exception {
        String def = indexDef("gdrive_import_jobs", "uq_gdrive_import_jobs_active_project");
        assertThat(def).startsWith("CREATE UNIQUE INDEX").contains("(project_id)")
                .contains("'QUEUED'").contains("'RUNNING'").contains("'AWAITING_DECISION'");
    }

    @Test
    @DisplayName("no ABAC resource is seeded for the decisions table (design G2)")
    void noResourceSeeded() throws Exception {
        try (Connection c = connection(); var st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM resources WHERE code ILIKE '%DECISION%'")) {
            rs.next();
            assertThat(rs.getLong(1)).isZero();
        }
    }

    @Test
    @DisplayName("re-running the changelog is a no-op")
    void rerunIsNoOp() throws Exception {
        Map<String, String> decisions = columns("gdrive_import_decisions");
        Map<String, String> jobs = columns("gdrive_import_jobs");
        String index = indexDef("gdrive_import_jobs", "uq_gdrive_import_jobs_active_project");
        updateAll();
        assertThat(columns("gdrive_import_decisions")).isEqualTo(decisions);
        assertThat(columns("gdrive_import_jobs")).isEqualTo(jobs);
        assertThat(indexDef("gdrive_import_jobs", "uq_gdrive_import_jobs_active_project")).isEqualTo(index);
    }

    private static Map<String, String> columns(String table) throws Exception {
        Map<String, String> cols = new TreeMap<>();
        try (Connection c = connection(); var st = c.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT column_name, data_type, character_maximum_length, is_nullable "
                             + "FROM information_schema.columns WHERE table_schema = 'public' "
                             + "AND table_name = '" + table + "'")) {
            while (rs.next()) {
                String type = rs.getString(2);
                int len = rs.getInt(3);
                if (!rs.wasNull()) {
                    type = type + "(" + len + ")";
                }
                cols.put(rs.getString(1), type + "|" + rs.getString(4));
            }
        }
        return cols;
    }

    private static String indexDef(String table, String index) throws Exception {
        try (Connection c = connection(); var st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT indexdef FROM pg_indexes WHERE tablename = '" + table
                     + "' AND indexname = '" + index + "'")) {
            assertThat(rs.next()).as("index %s exists", index).isTrue();
            return rs.getString(1);
        }
    }

    private static Connection connection() throws Exception {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static void updateAll() throws Exception {
        try (Connection c = connection()) {
            Database db = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(c));
            try (Liquibase lb = new Liquibase(CHANGELOG, new ClassLoaderResourceAccessor(), db)) {
                lb.update(new Contexts());
            }
        }
    }

    private static void seedAdminUserIfPossible() throws Exception {
        try (Connection connection = connection(); var stmt = connection.createStatement()) {
            long adminRoleId;
            try (ResultSet rs = stmt.executeQuery(
                    "SELECT COALESCE((SELECT id FROM roles WHERE code = 'ADMIN' LIMIT 1), 0)")) {
                rs.next();
                adminRoleId = rs.getLong(1);
            }
            if (adminRoleId == 0) {
                return;
            }
            try (ResultSet rs = stmt.executeQuery(
                    "SELECT COUNT(*) FROM users u JOIN roles r ON u.role_id = r.id WHERE r.code = 'ADMIN'")) {
                rs.next();
                if (rs.getLong(1) > 0) {
                    return;
                }
            }
            stmt.executeUpdate(
                    "INSERT INTO users (name, email, role_id, active, locale, created_date, created_by) "
                            + "VALUES ('mig-admin', 'mig-admin@example.com', " + adminRoleId
                            + ", true, 'ru', NOW(), 'test')");
        }
    }
}
