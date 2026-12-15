package com.foremen.integration;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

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
import liquibase.changelog.ChangeSet;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;

/**
 * FOR-05-04c task 7.1 — migration test for {@code projects.source_file_*} (changeset 420) and the
 * import provenance column pairs (changeset 421).
 *
 * <p>Applies the changelog up to (not including) changeset 420, snapshots every column of the affected
 * tables, applies the rest, and proves each table gained exactly the new nullable columns while no
 * pre-existing column changed. Re-running the changelog is a no-op.
 *
 * <p>Note: the design's {@code amendments}, {@code schedule_bars}, {@code schedule_assignments} and
 * {@code project_materials} are the physical tables {@code estimate_amendments},
 * {@code project_schedule_bars}, {@code project_schedule_assignments} and {@code finishing_materials}.
 *
 * <p>Validates: Requirements 11.1, 12.1
 */
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ImportProvenanceMigrationIntegrationTest {

    private static final String CHANGELOG = "database_files/changelog.xml";

    private static final List<String> PROVENANCE_TABLES = List.of(
            "rooms", "offers", "procurement_documents", "estimate_amendments", "amendment_lines",
            "work_reports", "project_schedule_bars", "project_schedule_assignments", "project_members",
            "payment_tranches", "client_payments", "purchase_requests", "purchase_positions",
            "finishing_materials");

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withUrlParam("stringtype", "unspecified");

    /** table -> (column -> "type|nullable|default"). */
    private Map<String, Map<String, String>> before;
    private Map<String, Map<String, String>> after;

    @BeforeAll
    void migrate() throws Exception {
        if (!POSTGRES.isRunning()) {
            POSTGRES.start();
        }
        try {
            applyUpTo420();
        } catch (Exception first) {
            seedAdminUserIfPossible();
            applyUpTo420();
        }
        before = snapshot();
        updateAll();
        after = snapshot();
    }

    @Test
    @DisplayName("projects gains exactly source_file_id and source_file_name, both nullable")
    void projectsGainsSourceFileColumns() {
        Map<String, String> b = before.get("projects");
        Map<String, String> a = after.get("projects");
        assertThat(added(b, a)).containsExactlyInAnyOrder("source_file_id", "source_file_name");
        assertThat(a.get("source_file_id")).isEqualTo("character varying(128)|YES|");
        assertThat(a.get("source_file_name")).isEqualTo("character varying(512)|YES|");
        assertThat(unchanged(b, a)).isTrue();
    }

    @Test
    @DisplayName("every provenance table gains exactly import_job_id and import_section_code, nullable")
    void provenanceTablesGainExactlyTwoColumns() {
        for (String table : PROVENANCE_TABLES) {
            Map<String, String> b = before.get(table);
            Map<String, String> a = after.get(table);
            assertThat(b).as("table %s must exist", table).isNotNull();
            assertThat(added(b, a)).as(table).containsExactlyInAnyOrder("import_job_id", "import_section_code");
            assertThat(a.get("import_job_id")).as(table).isEqualTo("bigint|YES|");
            assertThat(a.get("import_section_code")).as(table).isEqualTo("character varying(40)|YES|");
            assertThat(unchanged(b, a)).as("%s existing columns unchanged", table).isTrue();
        }
    }

    @Test
    @DisplayName("re-running the changelog is a no-op")
    void rerunIsNoOp() throws Exception {
        updateAll();
        assertThat(snapshot()).isEqualTo(after);
    }

    private static Set<String> added(Map<String, String> b, Map<String, String> a) {
        Set<String> r = new TreeSet<>(a.keySet());
        r.removeAll(b.keySet());
        return r;
    }

    private static boolean unchanged(Map<String, String> b, Map<String, String> a) {
        return b.entrySet().stream().allMatch(e -> e.getValue().equals(a.get(e.getKey())));
    }

    private Map<String, Map<String, String>> snapshot() throws Exception {
        Map<String, Map<String, String>> out = new TreeMap<>();
        List<String> tables = new java.util.ArrayList<>(PROVENANCE_TABLES);
        tables.add("projects");
        try (Connection c = connection(); var st = c.createStatement()) {
            for (String t : tables) {
                Map<String, String> cols = new TreeMap<>();
                try (ResultSet rs = st.executeQuery(
                        "SELECT column_name, data_type, character_maximum_length, is_nullable, column_default "
                                + "FROM information_schema.columns WHERE table_schema = 'public' "
                                + "AND table_name = '" + t + "'")) {
                    while (rs.next()) {
                        String type = rs.getString(2);
                        int len = rs.getInt(3);
                        if (!rs.wasNull()) {
                            type = type + "(" + len + ")";
                        }
                        String def = rs.getString(5);
                        cols.put(rs.getString(1), type + "|" + rs.getString(4) + "|" + (def == null ? "" : def));
                    }
                }
                out.put(t, cols);
            }
        }
        return out;
    }

    private static Connection connection() throws Exception {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static void applyUpTo420() throws Exception {
        try (Connection c = connection()) {
            Database db = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(c));
            try (Liquibase lb = new Liquibase(CHANGELOG, new ClassLoaderResourceAccessor(), db)) {
                List<ChangeSet> unrun = lb.listUnrunChangeSets(new Contexts(), null);
                int idx = -1;
                for (int i = 0; i < unrun.size(); i++) {
                    if (unrun.get(i).getId().startsWith("420a-")) {
                        idx = i;
                        break;
                    }
                }
                if (idx > 0) {
                    lb.update(idx, new Contexts().toString());
                } else if (idx < 0) {
                    lb.update(new Contexts());
                }
            }
        }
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
