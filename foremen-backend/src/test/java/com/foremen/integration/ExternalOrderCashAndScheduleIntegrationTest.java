package com.foremen.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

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

import com.foremen.dao.BankAccountDao;
import com.foremen.dao.BankTransactionDao;
import com.foremen.dao.BankTransactionLinkDao;
import com.foremen.dao.ExternalOrderDao;
import com.foremen.dao.ExternalOrderInstallmentDao;
import com.foremen.dao.MaterialSellerDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.RoleDao;
import com.foremen.dao.UserDao;
import com.foremen.dao.model.BankAccountEntity;
import com.foremen.dao.model.BankAccountType;
import com.foremen.dao.model.BankTransactionEntity;
import com.foremen.dao.model.BankTransactionLinkEntity;
import com.foremen.dao.model.ExternalOrderEntity;
import com.foremen.dao.model.LinkKind;
import com.foremen.dao.model.MaterialSellerEntity;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectStatus;
import com.foremen.dao.model.SystemSource;
import com.foremen.dao.model.UserEntity;
import com.foremen.service.model.ExternalOrderInstallmentServiceModel;
import com.foremen.service.model.ExternalOrderServiceExtendedModel;
import com.foremen.service.procurement.externalorder.ExternalOrderLifecycleService;
import com.foremen.service.procurement.externalorder.ExternalOrderPaymentScheduleService;
import com.foremen.service.procurement.externalorder.ExternalOrderPaymentScheduleService.Input;
import com.foremen.service.procurement.externalorder.ExternalOrderPaymentScheduleService.Mode;
import com.foremen.service.procurement.externalorder.ExternalOrderStatus;
import com.foremen.service.procurement.externalorder.PaidSource;

/**
 * FOR-11-03 bug-report R6 #8, #9 against PostgreSQL with the real changelog (455-457):
 * <ul>
 *   <li>cash payment from a chosen register writes a SYSTEM {@code EXTERNAL_ORDER_CASH} expense on that register,
 *       linked {@code EXTERNAL_ORDER_PAYMENT}; the ledger rule marks the order PAID; unmark voids the entry and the
 *       order goes back to awaiting payment;</li>
 *   <li>an installment plan is stored and moves the order to {@code PAYMENT_SCHEDULED} (widened CHECK).</li>
 * </ul>
 *
 * <p>Repeatability: a fresh container per run; projects, sellers, registers and e-mails carry a per-run id.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.liquibase.enabled=false"
})
@Import(InMemoryImageStorageConfig.class)
@ActiveProfiles("integration-test")
@Testcontainers
@Tag("Feature: FOR-11-03, bug-report R6: cash payment and payment schedule")
class ExternalOrderCashAndScheduleIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withUrlParam("stringtype", "unspecified");

    private static boolean migrated;

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) throws Exception {
        if (!POSTGRES.isRunning()) {
            POSTGRES.start();
        }
        synchronized (ExternalOrderCashAndScheduleIntegrationTest.class) {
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

    @Autowired private ExternalOrderLifecycleService lifecycle;
    @Autowired private ExternalOrderPaymentScheduleService scheduleService;
    @Autowired private BankAccountDao accountDao;
    @Autowired private BankTransactionDao transactionDao;
    @Autowired private BankTransactionLinkDao linkDao;
    @Autowired private ExternalOrderDao orderDao;
    @Autowired private ExternalOrderInstallmentDao installmentDao;
    @Autowired private MaterialSellerDao sellerDao;
    @Autowired private ProjectDao projectDao;
    @Autowired private UserDao userDao;
    @Autowired private RoleDao roleDao;
    @Autowired private PlatformTransactionManager transactionManager;

    private final String runId = UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
    private int seq;

    @BeforeEach
    void loginAsAdmin() {
        Long adminId = tx().execute(s -> {
            UserEntity u = new UserEntity();
            u.setName("EO cash admin " + runId);
            u.setEmail("eo-cash+" + runId.toLowerCase(Locale.ROOT) + "-" + (++seq) + "@example.com");
            u.setRole(roleDao.findByCode("ADMIN").orElseThrow());
            u.setActive(true);
            return userDao.save(u).getId();
        });
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                adminId, null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
    }

    @AfterEach
    void logout() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void cashPaymentIsBookedOnTheChosenRegisterAndVoidedOnUnmark() {
        Long orderId = tx().execute(s -> newSentOrder().getId());
        Long registerId = tx().execute(s -> newRegister().getId());

        ExternalOrderServiceExtendedModel paid = lifecycle.markPaidInCash(orderId, null, null, registerId, null);

        assertThat(paid.getStatus()).isEqualTo(ExternalOrderStatus.PAID);
        assertThat(paid.getPaidSource()).isEqualTo(PaidSource.LEDGER);
        assertThat(paid.isCashPaid()).isTrue();
        BankTransactionEntity entry = tx().execute(s -> transactionDao
                .findBySystemSourceAndSystemSourceId(SystemSource.EXTERNAL_ORDER_CASH, orderId).orElseThrow());
        assertThat(entry.getAmount()).isEqualByComparingTo("-100.00");
        Long entryAccount = tx().execute(s -> transactionDao.findById(entry.getId()).orElseThrow().getAccount().getId());
        assertThat(entryAccount).isEqualTo(registerId);
        List<BankTransactionLinkEntity> links = tx().execute(s -> linkDao.findByTransactionIdOrderByIdAsc(entry.getId()));
        assertThat(links).hasSize(1);
        assertThat(links.get(0).getKind()).isEqualTo(LinkKind.EXTERNAL_ORDER_PAYMENT);

        ExternalOrderServiceExtendedModel reverted = lifecycle.unmarkPaid(orderId);

        assertThat(reverted.getStatus()).isEqualTo(ExternalOrderStatus.SENT_FOR_PAYMENT);
        assertThat(reverted.isCashPaid()).isFalse();
        java.util.Optional<BankTransactionEntity> gone = tx().execute(s -> transactionDao
                .findBySystemSourceAndSystemSourceId(SystemSource.EXTERNAL_ORDER_CASH, orderId));
        assertThat(gone).isEmpty();
        ExternalOrderEntity stored = orderDao.findById(orderId).orElseThrow();
        assertThat(stored.getPaidSource()).isNull();
    }

    @Test
    void installmentPlanIsStoredAndSchedulesThePayment() {
        Long orderId = tx().execute(s -> newSentOrder().getId());
        LocalDate today = LocalDate.now(ZoneOffset.UTC);

        ExternalOrderServiceExtendedModel scheduled = scheduleService.apply(orderId, new Input(Mode.INSTALLMENTS,
                null, null, List.of(
                        new ExternalOrderInstallmentServiceModel(null, null, today.plusDays(30), new BigDecimal("40.00"),
                                null, null, false),
                        new ExternalOrderInstallmentServiceModel(null, null, today.plusDays(60), new BigDecimal("60.00"),
                                null, null, false))));

        assertThat(scheduled.getStatus()).isEqualTo(ExternalOrderStatus.PAYMENT_SCHEDULED);
        assertThat(scheduled.getPaymentDueDate()).isEqualTo(today.plusDays(60));
        assertThat(scheduled.getInstallments()).hasSize(2);
        assertThat(scheduled.getInstallmentCount()).isEqualTo(2);
        List<com.foremen.dao.model.ExternalOrderInstallmentEntity> rows =
                tx().execute(s -> installmentDao.findByExternalOrderId(orderId));
        assertThat(rows).hasSize(2);
        assertThat(orderDao.findById(orderId).orElseThrow().getStatus()).isEqualTo(ExternalOrderStatus.PAYMENT_SCHEDULED);

        ExternalOrderServiceExtendedModel deferred = scheduleService.apply(orderId,
                new Input(Mode.DEFERRAL, null, 14, null));
        assertThat(deferred.getStatus()).isEqualTo(ExternalOrderStatus.PAYMENT_SCHEDULED);
        assertThat(deferred.getPaymentDeferralDays()).isEqualTo(14);
        List<com.foremen.dao.model.ExternalOrderInstallmentEntity> none =
                tx().execute(s -> installmentDao.findByExternalOrderId(orderId));
        assertThat(none).isEmpty();
    }

    // --- fixtures ---

    private TransactionTemplate tx() {
        return new TransactionTemplate(transactionManager);
    }

    /** A SENT_FOR_PAYMENT order without lines whose payable gross is its 100.00 delivery cost. */
    private ExternalOrderEntity newSentOrder() {
        ProjectEntity project = new ProjectEntity();
        project.setName("EO cash " + runId + "-" + (++seq));
        project.setStatus(ProjectStatus.ACTIVE);
        projectDao.save(project);
        MaterialSellerEntity seller = new MaterialSellerEntity();
        seller.setCode("EO-CASH-" + runId + "-" + seq);
        seller.setNameRU("Продавец " + runId);
        seller.setNamePL("Sprzedawca " + runId);
        sellerDao.save(seller);
        ExternalOrderEntity order = new ExternalOrderEntity();
        order.setProject(project);
        order.setSeller(seller);
        order.setStatus(ExternalOrderStatus.SENT_FOR_PAYMENT);
        order.setDeliveryCostNet(new BigDecimal("100.00"));
        order.setSentAt(OffsetDateTime.now(ZoneOffset.UTC));
        return orderDao.save(order);
    }

    private BankAccountEntity newRegister() {
        BankAccountEntity account = new BankAccountEntity();
        account.setType(BankAccountType.CASH);
        account.setName("Kasa EO cash " + runId + "-" + (++seq));
        account.setCurrency("PLN");
        return accountDao.save(account);
    }
}
