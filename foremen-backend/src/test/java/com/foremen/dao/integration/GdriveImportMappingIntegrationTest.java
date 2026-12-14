package com.foremen.dao.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDateTime;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.GdriveImportSectionDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.RoleDao;
import com.foremen.dao.UserDao;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.GdriveImportSectionEntity;
import com.foremen.dao.model.GdriveImportSectionStatus;
import com.foremen.dao.model.GdriveImportStatus;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectStatus;
import com.foremen.dao.model.UserEntity;

import liquibase.Contexts;
import liquibase.Liquibase;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;

/**
 * FOR-05-04b task 1.1 — validates the {@code gdrive_import_jobs} / {@code gdrive_import_sections}
 * mapping and the {@code imported} columns of {@code users} and {@code procurement_documents} against
 * changeset {@code 412} ({@code ddl-auto=validate}), the partial unique index (one non-terminal job per
 * project), {@code UNIQUE (job_id, code)}, the jsonb round trip and the DAO lookups.
 *
 * <p>Repeatability: fresh container per run; project names / emails carry a per-run id.
 *
 * <p>Validates: Requirements 3.2, 3.6, 8.3, 11.6, 18.1, 21.8
 */
@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.properties.hibernate.hbm2ddl.schema_filter_provider="
                + "com.foremen.dao.integration.GdriveImportMappingIntegrationTest$TablesSchemaFilterProvider",
        "spring.liquibase.enabled=false"
})
@ActiveProfiles("integration-test")
@Testcontainers
@Tag("Feature: FOR-05-04b-gdrive-project-import, task 1.1: mapping vs schema 412")
class GdriveImportMappingIntegrationTest {

    private static final String CHANGELOG = "database_files/changelog.xml";
    private static final Set<String> VALIDATED_TABLES =
            Set.of("gdrive_import_jobs", "gdrive_import_sections", "users", "procurement_documents");

    /** Restricts Hibernate schema validation to the FOR-05-04b tables and the two extended ones. */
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

    @Autowired private GdriveImportJobDao jobDao;
    @Autowired private GdriveImportSectionDao sectionDao;
    @Autowired private ProjectDao projectDao;
    @Autowired private UserDao userDao;
    @Autowired private RoleDao roleDao;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactionManager;

    private final String runId = UUID.randomUUID().toString().substring(0, 8).toLowerCase(Locale.ROOT);

    private TransactionTemplate tx() {
        return new TransactionTemplate(transactionManager);
    }

    private ProjectEntity newProject() {
        ProjectEntity project = new ProjectEntity();
        project.setName("Gdrive import project " + runId + "-" + UUID.randomUUID());
        project.setStatus(ProjectStatus.ACTIVE);
        return projectDao.save(project);
    }

    private UserEntity newUser() {
        UserEntity user = new UserEntity();
        user.setName("Gdrive import user " + runId);
        user.setEmail("gdrive+" + UUID.randomUUID() + "@example.com");
        user.setRole(roleDao.findByCode("ADMIN").orElseThrow());
        user.setActive(true);
        return userDao.save(user);
    }

    private GdriveImportJobEntity newJob(Long projectId, Long userId, GdriveImportStatus status) {
        GdriveImportJobEntity job = new GdriveImportJobEntity();
        job.setProjectId(projectId);
        job.setCreatedById(userId);
        job.setFileId("file-" + runId);
        job.setFileName("lok.xlsx");
        job.setStatus(status);
        job.setStartedAt(LocalDateTime.now());
        return job;
    }

    private GdriveImportSectionEntity newSection(Long jobId, String code) {
        GdriveImportSectionEntity section = new GdriveImportSectionEntity();
        section.setJobId(jobId);
        section.setCode(code);
        return section;
    }

    @Test
    @DisplayName("persists a job with jsonb report and finds the active job by project")
    void jobRoundTrip() {
        Long[] ids = tx().execute(s -> {
            ProjectEntity project = newProject();
            GdriveImportJobEntity job = newJob(project.getId(), newUser().getId(), GdriveImportStatus.RUNNING);
            job.setReport(Map.of("review", Map.of("verdict", "SUCCESS")));
            jobDao.save(job);
            return new Long[] {project.getId(), job.getId()};
        });

        tx().executeWithoutResult(s -> {
            GdriveImportJobEntity found = jobDao.findActiveByProjectId(ids[0]).orElseThrow();
            assertThat(found.getId()).isEqualTo(ids[1]);
            assertThat(found.isCancelRequested()).isFalse();
            assertThat(found.getReport()).containsKey("review");
            assertThat(jobDao.findFirstByProjectIdOrderByIdDesc(ids[0])).isPresent();
        });
        assertThat(jobDao.findActiveByProjectId(-1L)).isEmpty();
        assertThat(GdriveImportStatus.RUNNING.isTerminal()).isFalse();
        assertThat(GdriveImportStatus.CANCELLED.isTerminal()).isTrue();
    }

    @Test
    @DisplayName("partial unique index: one non-terminal job per project, terminal jobs do not count")
    void onlyOneActiveJobPerProject() {
        Long[] ids = tx().execute(s -> new Long[] {newProject().getId(), newUser().getId()});

        tx().executeWithoutResult(s -> jobDao.save(newJob(ids[0], ids[1], GdriveImportStatus.QUEUED)));
        assertThatThrownBy(() -> tx().executeWithoutResult(
                s -> jobDao.save(newJob(ids[0], ids[1], GdriveImportStatus.RUNNING))))
                .isInstanceOf(DataIntegrityViolationException.class);

        tx().executeWithoutResult(s -> {
            jobDao.save(newJob(ids[0], ids[1], GdriveImportStatus.FAILED));
            jobDao.save(newJob(ids[0], ids[1], GdriveImportStatus.COMPLETED));
        });
        assertThat(jobDao.findActiveByProjectId(ids[0])).isPresent();
    }

    @Test
    @DisplayName("sections: defaults, jsonb part, UNIQUE (job_id, code), cascade on project delete")
    void sectionsMappingAndUniqueness() {
        Long[] ids = tx().execute(s -> {
            ProjectEntity project = newProject();
            GdriveImportJobEntity job =
                    jobDao.save(newJob(project.getId(), newUser().getId(), GdriveImportStatus.QUEUED));
            GdriveImportSectionEntity section = newSection(job.getId(), "ROOMS");
            section.setPart(Map.of("checkpoints", List.of(Map.of("code", "roomsCreated"))));
            sectionDao.save(section);
            return new Long[] {project.getId(), job.getId()};
        });

        tx().executeWithoutResult(s -> {
            GdriveImportSectionEntity found = sectionDao.findByJobIdAndCode(ids[1], "ROOMS").orElseThrow();
            assertThat(found.getStatus()).isEqualTo(GdriveImportSectionStatus.WAITING);
            assertThat(found.getTotal()).isNull();
            assertThat(found.getDone()).isZero();
            assertThat(found.getPart()).containsKey("checkpoints");
            assertThat(sectionDao.findByJobIdOrderByIdAsc(ids[1])).hasSize(1);
        });

        assertThatThrownBy(() -> tx().executeWithoutResult(s -> sectionDao.save(newSection(ids[1], "ROOMS"))))
                .isInstanceOf(DataIntegrityViolationException.class);

        tx().executeWithoutResult(s -> jdbc.update("DELETE FROM projects WHERE id = ?", ids[0]));
        assertThat(sectionDao.findByJobIdOrderByIdAsc(ids[1])).isEmpty();
        assertThat(jobDao.findById(ids[1])).isEmpty();
    }

    @Test
    @DisplayName("users.imported defaults to false and round-trips; procurement_documents.imported exists")
    void importedFlags() {
        Long userId = tx().execute(s -> newUser().getId());
        assertThat(userDao.findById(userId).orElseThrow().isImported()).isFalse();

        tx().executeWithoutResult(s -> {
            UserEntity user = userDao.findById(userId).orElseThrow();
            user.setImported(true);
            userDao.save(user);
        });
        assertThat(userDao.findById(userId).orElseThrow().isImported()).isTrue();

        Integer docColumns = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.columns WHERE table_name = 'procurement_documents' "
                        + "AND column_name = 'imported' AND is_nullable = 'NO'", Integer.class);
        assertThat(docColumns).isEqualTo(1);
    }
}
