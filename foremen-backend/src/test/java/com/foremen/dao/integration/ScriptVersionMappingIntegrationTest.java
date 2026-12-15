package com.foremen.dao.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.hibernate.boot.model.relational.Namespace;
import org.hibernate.boot.model.relational.Sequence;
import org.hibernate.mapping.Table;
import org.hibernate.tool.schema.spi.SchemaFilter;
import org.hibernate.tool.schema.spi.SchemaFilterProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.foremen.dao.ScriptVersionDao;
import com.foremen.dao.model.ScriptVersionEntity;
import com.foremen.dao.model.ScriptVersionOrigin;
import com.foremen.dao.model.ScriptVersionStatus;

import liquibase.Contexts;
import liquibase.Liquibase;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;

/**
 * FOR-05-04c task 1.1 — validates the {@code gdrive_import_script_versions} mapping and the new nullable
 * columns of {@code gdrive_import_jobs} / {@code gdrive_import_sections} against changeset {@code 415}
 * ({@code ddl-auto=validate}), {@code UNIQUE (group_code, version_no)}, the jsonb round trip, the DAO
 * lookups, and that re-running the changelog is a no-op.
 *
 * <p>Repeatability: fresh container per run; group codes carry a per-run id.
 *
 * <p>Validates: Requirements 1.1, 1.2
 */
@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.properties.hibernate.hbm2ddl.schema_filter_provider="
                + "com.foremen.dao.integration.ScriptVersionMappingIntegrationTest$TablesSchemaFilterProvider",
        "spring.liquibase.enabled=false"
})
@ActiveProfiles("integration-test")
@Testcontainers
@Tag("Feature: FOR-05-04c-gdrive-import-scripts-and-section-actions, task 1.1: mapping vs schema 415")
class ScriptVersionMappingIntegrationTest {

    private static final String CHANGELOG = "database_files/changelog.xml";
    private static final Set<String> VALIDATED_TABLES =
            Set.of("gdrive_import_script_versions", "gdrive_import_jobs", "gdrive_import_sections");

    /** Restricts Hibernate schema validation to the tables this spec adds or extends. */
    public static class TablesSchemaFilterProvider implements SchemaFilterProvider {
        private static final SchemaFilter ONLY_TABLES = new SchemaFilter() {
            @Override
            public boolean includeNamespace(Namespace namespace) {
                return true;
            }

            @Override
            public boolean includeTable(Table table) {
                return VALIDATED_TABLES.contains(table.getName().replace("\"", "").toLowerCase(Locale.ROOT));
            }

            @Override
            public boolean includeSequence(Sequence sequence) {
                return false;
            }
        };

        @Override
        public SchemaFilter getCreateFilter() {
            return SchemaFilter.ALL;
        }

        @Override
        public SchemaFilter getDropFilter() {
            return SchemaFilter.ALL;
        }

        @Override
        public SchemaFilter getTruncatorFilter() {
            return SchemaFilter.ALL;
        }

        @Override
        public SchemaFilter getMigrateFilter() {
            return SchemaFilter.ALL;
        }

        @Override
        public SchemaFilter getValidateFilter() {
            return ONLY_TABLES;
        }
    }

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
            // A changeset may need an ADMIN user the app seeds at startup: seed one and resume.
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

    @Autowired private ScriptVersionDao dao;
    @Autowired private JdbcTemplate jdbc;

    private final String groupCode = "G" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);

    private ScriptVersionEntity newVersion(int no, ScriptVersionStatus status) {
        ScriptVersionEntity v = new ScriptVersionEntity();
        v.setGroupCode(groupCode);
        v.setVersionNo(no);
        v.setOrigin(no == 1 ? ScriptVersionOrigin.SEED : ScriptVersionOrigin.AI);
        v.setStatus(status);
        v.setSource("print('v" + no + "')");
        return v;
    }

    @Test
    @DisplayName("persists versions with defaults and jsonb prompt_context; group + status lookups work")
    void roundTripAndLookups() {
        ScriptVersionEntity v1 = newVersion(1, ScriptVersionStatus.INACTIVE);
        ScriptVersionEntity v2 = newVersion(2, ScriptVersionStatus.ACTIVE);
        v2.setPromptContext(Map.of("failingVersionId", 1, "failureCodes", List.of("scriptTimeout")));
        dao.save(v1);
        dao.save(v2);
        dao.save(newVersion(3, ScriptVersionStatus.FAILED));

        ScriptVersionEntity found = dao.findByGroupCodeAndVersionNo(groupCode, 2).orElseThrow();
        assertThat(found.getCreatedAt()).isNotNull();
        assertThat(found.getSuccessCount()).isZero();
        assertThat(found.getFailureCount()).isZero();
        assertThat(found.getPromptContext()).containsKey("failureCodes");
        assertThat(dao.findByGroupCodeAndStatusOrderByVersionNoDesc(groupCode, ScriptVersionStatus.ACTIVE))
                .extracting(ScriptVersionEntity::getVersionNo).containsExactly(2);
        assertThat(dao.findByGroupCodeOrderByVersionNoDesc(groupCode))
                .extracting(ScriptVersionEntity::getVersionNo).containsExactly(3, 2, 1);
        assertThat(dao.findMaxVersionNo(groupCode)).isEqualTo(3);
        assertThat(dao.existsByGroupCode(groupCode)).isTrue();
        assertThat(dao.existsByGroupCode("NO_SUCH_" + groupCode)).isFalse();
        assertThat(dao.findMaxVersionNo("NO_SUCH_" + groupCode)).isNull();
    }

    @Test
    @DisplayName("UNIQUE (group_code, version_no) rejects a duplicate version number")
    void uniqueGroupAndVersion() {
        dao.save(newVersion(1, ScriptVersionStatus.ACTIVE));
        assertThatThrownBy(() -> dao.saveAndFlush(newVersion(1, ScriptVersionStatus.ACTIVE)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("new job and section columns exist and are nullable")
    void newColumnsAreNullable() {
        Integer jobCols = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.columns WHERE table_name = 'gdrive_import_jobs' "
                        + "AND column_name IN ('mode','target_sections','source_file_id','source_file_name') "
                        + "AND is_nullable = 'YES'", Integer.class);
        Integer sectionCols = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.columns WHERE table_name = 'gdrive_import_sections' "
                        + "AND column_name IN ('script_version_id','attempts_tried','generated_version_id',"
                        + "'mode_override') AND is_nullable = 'YES'", Integer.class);
        assertThat(jobCols).isEqualTo(4);
        assertThat(sectionCols).isEqualTo(4);
    }

    @Test
    @DisplayName("re-running the changelog on the migrated schema is a no-op")
    void rerunIsIdempotent() throws Exception {
        runLiquibase();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_name = 'gdrive_import_script_versions'",
                Integer.class)).isEqualTo(1);
    }
}
