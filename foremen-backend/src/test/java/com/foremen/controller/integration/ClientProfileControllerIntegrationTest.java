package com.foremen.controller.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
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
import com.foremen.dao.ClientProfileDao;
import com.foremen.dao.InviteTokenDao;
import com.foremen.dao.RefreshTokenDao;
import com.foremen.dao.RoleDao;
import com.foremen.dao.UserDao;
import com.foremen.dao.model.ClientProfileEntity;
import com.foremen.dao.model.OperationEntity;
import com.foremen.dao.model.ResourceEntity;
import com.foremen.dao.model.RoleEntity;
import com.foremen.dao.model.RoleResourceEntity;
import com.foremen.dao.model.UserEntity;
import com.foremen.service.UserService;
import com.foremen.service.audit.AuditLogDao;
import com.foremen.service.audit.AuditLogEntity;
import com.foremen.service.mail.InvitationMailSender;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * FOR-05-14 task 2.1: client profile auto-create, own and staff endpoints, access rules and audit.
 *
 * <p>Repeatability: every user gets a per-run unique e-mail and {@link #cleanUp()} removes the rows
 * the scenarios create.
 *
 * <p>Validates: Requirements 2.1, 2.3, 2.4, 2.9
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@Testcontainers
@ActiveProfiles("integration-test")
class ClientProfileControllerIntegrationTest {

    private static final String RESOURCE = "CLIENT_PROFILES";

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
    private final String runId = UUID.randomUUID().toString().substring(0, 8);

    @Autowired private MockMvc mockMvc;
    @Autowired private JwtTokenProvider jwtTokenProvider;
    @Autowired private RoleDao roleDao;
    @Autowired private UserDao userDao;
    @Autowired private ClientProfileDao clientProfileDao;
    @Autowired private AuditLogDao auditLogDao;
    @Autowired private UserService userService;
    @Autowired private InviteTokenDao inviteTokenDao;
    @Autowired private RefreshTokenDao refreshTokenDao;
    @Autowired private PlatformTransactionManager transactionManager;
    @PersistenceContext private EntityManager entityManager;

    /** Keeps the invite flow off SMTP. */
    @MockitoBean private InvitationMailSender invitationMailSender;

    private TransactionTemplate tx;

    @BeforeEach
    void seed() {
        tx = new TransactionTemplate(transactionManager);
        tx.executeWithoutResult(status -> {
            ResourceEntity resource = new ResourceEntity();
            resource.setCode(RESOURCE);
            resource.setNameRU("Данные клиентов");
            resource.setNamePL("Dane klientów");
            resource.setDescriptionRU("d");
            resource.setDescriptionPL("d");
            entityManager.persist(resource);
            OperationEntity read = operation("READ");
            OperationEntity update = operation("UPDATE");
            grant("CLIENT", resource, read, update);
            ensureRole("ADMIN");
            entityManager.flush();
        });
    }

    @AfterEach
    void cleanUp() {
        tx.executeWithoutResult(status -> {
            clientProfileDao.deleteAll();
            auditLogDao.deleteAll();
            inviteTokenDao.deleteAll();
            refreshTokenDao.deleteAll();
            // Saving a profile notifies staff (ClientDataNotificationEmitter); those rows reference users.
            entityManager.createNativeQuery("DELETE FROM notifications").executeUpdate();
            userDao.deleteAll();
            entityManager.createNativeQuery("DELETE FROM role_resource_operations").executeUpdate();
            entityManager.createNativeQuery("DELETE FROM role_resources").executeUpdate();
            roleDao.deleteAll();
            entityManager.createNativeQuery("DELETE FROM resources").executeUpdate();
            entityManager.createNativeQuery("DELETE FROM operations").executeUpdate();
        });
    }

    @Test
    @DisplayName("creating a CLIENT user creates a prefilled profile and a CREATE audit row")
    void clientCreation_createsProfile() {
        RoleEntity clientRole = ensureRoleTx("CLIENT");
        UserEntity client = userService.createClient("Jan Kowalski", email("auto"), "+48123", "pl", clientRole);

        tx.executeWithoutResult(status -> {
            ClientProfileEntity profile = clientProfileDao.findByUserId(client.getId()).orElseThrow();
            assertThat(profile.getName()).isEqualTo("Jan Kowalski");
            assertThat(profile.getPhone()).isEqualTo("+48123");
            assertThat(profile.getDocumentEmail()).isEqualTo(client.getEmail());
            List<AuditLogEntity> audit = auditLogDao.findByEntityClassAndEntityIdOrderByPerformedAtAsc(
                    "ClientProfileEntity", profile.getId());
            assertThat(audit).extracting(AuditLogEntity::getOperation).containsExactly("CREATE");
        });
    }

    @Test
    @DisplayName("a client reads and saves their own profile; the save is audited; NIP is kept for a company only")
    void ownProfile_readSaveAudit() throws Exception {
        UserEntity client = createClientUser("own");

        MvcResult read = mockMvc.perform(get("/api/client-profile/me")
                .header("Authorization", bearer(client, "CLIENT"))).andReturn();
        assertThat(read.getResponse().getStatus()).isEqualTo(200);

        MvcResult saved = mockMvc.perform(put("/api/client-profile/me")
                .header("Authorization", bearer(client, "CLIENT"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"clientType":"COMPANY","name":"ACME Sp. z o.o.","nip":"PL 123-456-32-18",
                         "address":"ul. Testowa 1, Warszawa","phone":"+48111","documentEmail":"docs@acme.pl"}
                        """)).andReturn();
        assertThat(saved.getResponse().getStatus()).isEqualTo(200);
        JsonNode body = objectMapper.readTree(saved.getResponse().getContentAsString());
        assertThat(body.path("clientType").asText()).isEqualTo("COMPANY");
        assertThat(body.path("nip").asText()).isEqualTo("1234563218");

        mockMvc.perform(put("/api/client-profile/me")
                .header("Authorization", bearer(client, "CLIENT"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"clientType\":\"PERSON\",\"name\":\"Jan\",\"nip\":\"1234563218\"}")).andReturn();

        tx.executeWithoutResult(status -> {
            ClientProfileEntity profile = clientProfileDao.findByUserId(client.getId()).orElseThrow();
            assertThat(profile.getNip()).as("NIP is dropped for a person").isNull();
            List<AuditLogEntity> audit = auditLogDao.findByEntityClassAndEntityIdOrderByPerformedAtAsc(
                    "ClientProfileEntity", profile.getId());
            assertThat(audit).extracting(AuditLogEntity::getOperation).contains("CREATE", "UPDATE");
            assertThat(audit.get(audit.size() - 1).getPerformedBy()).isEqualTo(String.valueOf(client.getId()));
        });
    }

    @Test
    @DisplayName("an invalid NIP of a company is rejected with 400")
    void invalidNip_returns400() throws Exception {
        UserEntity client = createClientUser("badnip");
        MvcResult result = mockMvc.perform(put("/api/client-profile/me")
                .header("Authorization", bearer(client, "CLIENT"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"clientType\":\"COMPANY\",\"name\":\"X\",\"nip\":\"12345\"}")).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    @DisplayName("a client cannot reach another client's profile; ADMIN can")
    void staffEndpoint_accessRules() throws Exception {
        UserEntity own = createClientUser("a");
        UserEntity other = createClientUser("b");

        MvcResult denied = mockMvc.perform(get("/api/client-profile/by-user/" + other.getId())
                .header("Authorization", bearer(own, "CLIENT"))).andReturn();
        assertThat(denied.getResponse().getStatus()).isEqualTo(403);

        MvcResult allowedSelf = mockMvc.perform(get("/api/client-profile/by-user/" + own.getId())
                .header("Authorization", bearer(own, "CLIENT"))).andReturn();
        assertThat(allowedSelf.getResponse().getStatus()).isEqualTo(200);

        UserEntity admin = createUser("admin", "ADMIN");
        MvcResult adminRead = mockMvc.perform(put("/api/client-profile/by-user/" + other.getId())
                .header("Authorization", bearer(admin, "ADMIN"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"clientType\":\"PERSON\",\"name\":\"Set by staff\"}")).andReturn();
        assertThat(adminRead.getResponse().getStatus()).isEqualTo(200);
        JsonNode body = objectMapper.readTree(adminRead.getResponse().getContentAsString());
        assertThat(body.path("name").asText()).isEqualTo("Set by staff");
    }

    // --- helpers ---

    private UserEntity createClientUser(String tag) {
        return createUser(tag, "CLIENT");
    }

    private UserEntity createUser(String tag, String roleCode) {
        RoleEntity role = ensureRoleTx(roleCode);
        UserEntity user = new UserEntity();
        user.setName("User " + tag);
        user.setEmail(email(tag));
        user.setRole(role);
        user.setActive(true);
        return userDao.save(user);
    }

    private String email(String tag) {
        return "cp+" + tag + "-" + runId + "@example.com";
    }

    private String bearer(UserEntity user, String roleCode) {
        return "Bearer " + jwtTokenProvider.generateAccessToken(user.getId(), roleCode, user.getEmail());
    }

    private RoleEntity ensureRoleTx(String code) {
        return tx.execute(status -> ensureRole(code));
    }

    private RoleEntity ensureRole(String code) {
        return roleDao.findByCode(code).orElseGet(() -> {
            RoleEntity role = new RoleEntity();
            role.setCode(code);
            role.setNameRU("Роль " + code);
            role.setNamePL("Rola " + code);
            role.setSystem(true);
            return roleDao.save(role);
        });
    }

    private OperationEntity operation(String code) {
        OperationEntity operation = new OperationEntity();
        operation.setCode(code);
        operation.setNameRU("Операция " + code);
        operation.setNamePL("Operacja " + code);
        entityManager.persist(operation);
        return operation;
    }

    private void grant(String roleCode, ResourceEntity resource, OperationEntity... operations) {
        RoleEntity role = ensureRole(roleCode);
        RoleResourceEntity rr = new RoleResourceEntity();
        rr.setRole(role);
        rr.setResource(resource);
        for (OperationEntity op : operations) {
            rr.getOperations().add(op);
        }
        role.getRoleResources().add(rr);
        roleDao.save(role);
    }
}
