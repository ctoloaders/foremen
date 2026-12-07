package com.foremen.service.clientpayment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.foremen.dao.ClientPaymentDao;
import com.foremen.dao.ClientProformaCashPaymentDao;
import com.foremen.dao.model.ClientPaymentEntity;
import com.foremen.dao.model.ClientProformaCashPaymentEntity;
import com.foremen.dao.model.ClientProformaEntity;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.UserEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.audit.AuditLogDao;
import com.foremen.service.audit.AuditLogEntity;
import com.foremen.service.clientpayment.ProformaCashPaymentService.CashInput;
import com.foremen.service.procurement.access.ProcurementProjectAccess;
import com.foremen.service.procurement.proforma.ProformaPaymentRecompute;
import com.foremen.service.procurement.proforma.ProformaStatus;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

/**
 * FOR-11-07 task 2.4: rules of {@link ProformaCashPaymentService} (add, void, guards, audit).
 *
 * <p>Validates: Requirements 4.3, 4.4, 13.2
 */
class ProformaCashPaymentServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 3, 10);

    private final ClientPaymentDao paymentDao = mock(ClientPaymentDao.class);
    private final ClientProformaCashPaymentDao cashDao = mock(ClientProformaCashPaymentDao.class);
    private final ClientPaymentService paymentService = mock(ClientPaymentService.class);
    private final ClientPaymentAudienceResolver audience = mock(ClientPaymentAudienceResolver.class);
    private final ProcurementProjectAccess access = mock(ProcurementProjectAccess.class);
    private final ProformaPaymentRecompute recompute = mock(ProformaPaymentRecompute.class);
    private final AuditLogDao auditDao = mock(AuditLogDao.class);
    private final EntityManager em = mock(EntityManager.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-03-10T10:00:00Z"), ZoneOffset.UTC);
    private final ProformaCashPaymentService service = new ProformaCashPaymentService(paymentDao, cashDao,
            paymentService, audience, access, recompute, auditDao, em, clock);

    private ClientProformaEntity proforma;

    @BeforeEach
    void setUp() {
        ProjectEntity project = new ProjectEntity();
        project.setId(9L);
        proforma = new ClientProformaEntity();
        proforma.setId(5L);
        proforma.setProject(project);
        proforma.setStatus(ProformaStatus.ISSUED);
        proforma.setTotalGross(new BigDecimal("100.00"));
        ClientPaymentEntity payment = proforma.getPayment();
        payment.setId(3L);
        payment.setProject(project);
        payment.setKind(ClientPaymentKind.MATERIALS);
        payment.setProforma(proforma);
        when(paymentDao.findById(3L)).thenReturn(Optional.of(payment));
        when(audience.visibility()).thenReturn(ClientPaymentVisibility.ALL);
        when(access.allowedProjectIds(7L)).thenReturn(Set.of(9L));
        when(em.find(ClientProformaEntity.class, 5L, LockModeType.PESSIMISTIC_WRITE)).thenReturn(proforma);
        when(em.getReference(any(), any())).thenAnswer(i -> {
            UserEntity u = new UserEntity();
            u.setId((Long) i.getArgument(1));
            return u;
        });
        when(cashDao.save(any())).thenAnswer(i -> i.getArgument(0));
        when(recompute.paidOf(5L)).thenReturn(BigDecimal.ZERO);
        login("ROLE_MANAGER");
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void addWritesCashRowAuditAndRecomputesOnce() {
        var view = service.add(3L, new CashInput(new BigDecimal("40.00"), TODAY, null, "  cash  "));

        assertThat(view.amount()).isEqualByComparingTo("40.00");
        assertThat(view.note()).isEqualTo("cash");
        assertThat(view.receivedByUserId()).isEqualTo(7L);
        assertThat(view.voided()).isFalse();
        var audit = org.mockito.ArgumentCaptor.forClass(AuditLogEntity.class);
        verify(auditDao).save(audit.capture());
        assertThat(audit.getValue().getEntityClass()).isEqualTo("ClientProformaCashPaymentEntity");
        assertThat(audit.getValue().getOperation()).isEqualTo("CREATE");
        verify(recompute).recompute(5L);
    }

    @Test
    @SuppressWarnings("unchecked")
    void addWritesASystemCashIncomeLinkedToTheProformaAndVoidRemovesIt() {
        // FOR-11-07 bug-report R1 #1
        var ledger = mock(com.foremen.service.bank.cash.CashLedgerService.class);
        service.setCashLedger(ledger);
        UserEntity client = new UserEntity();
        client.setId(44L);
        client.setName("Jan Klient");
        jakarta.persistence.TypedQuery<UserEntity> query = mock(jakarta.persistence.TypedQuery.class);
        when(em.createQuery(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.eq(UserEntity.class)))
                .thenReturn(query);
        when(query.setParameter(org.mockito.ArgumentMatchers.anyString(), any())).thenReturn(query);
        when(query.setMaxResults(org.mockito.ArgumentMatchers.anyInt())).thenReturn(query);
        when(query.getResultList()).thenReturn(java.util.List.of(client));
        when(cashDao.save(any())).thenAnswer(i -> {
            ClientProformaCashPaymentEntity c = i.getArgument(0);
            if (c.getId() == null) {
                c.setId(81L);
            }
            return c;
        });
        proforma.setNumber("PF/2026/000001");

        service.add(3L, new CashInput(new BigDecimal("40.00"), TODAY, null, null, 12L));

        var entry = org.mockito.ArgumentCaptor.forClass(com.foremen.service.bank.cash.CashLedgerService.SystemEntry.class);
        verify(ledger).recordSystemEntry(entry.capture());
        var e = entry.getValue();
        assertThat(e.source()).isEqualTo(com.foremen.dao.model.SystemSource.PROFORMA_CASH);
        assertThat(e.sourceId()).isEqualTo(81L);
        assertThat(e.accountId()).isEqualTo(12L);
        assertThat(e.direction()).isEqualTo(com.foremen.service.bank.cash.CashDirection.INCOME);
        assertThat(e.payerUserId()).isEqualTo(44L);
        assertThat(e.receivedByUserId()).isEqualTo(7L);
        assertThat(e.counterparty()).isEqualTo("Jan Klient");
        assertThat(e.link().clientProformaId()).isEqualTo(5L);
        var saved = org.mockito.ArgumentCaptor.forClass(ClientProformaCashPaymentEntity.class);
        verify(cashDao).save(saved.capture());
        assertThat(saved.getValue().isLedgerLinked()).isTrue();

        ClientProformaCashPaymentEntity row = saved.getValue();
        when(cashDao.findById(81L)).thenReturn(Optional.of(row));
        service.voidPayment(3L, 81L, "mistake");
        verify(ledger).deleteSystemEntry(com.foremen.dao.model.SystemSource.PROFORMA_CASH, 81L);
    }

    @Test
    void addRejectsNonPositiveOrOverPrecisionAmount() {
        for (String amount : new String[] {"0.00", "-1.00", "1.005"}) {
            assertThatThrownBy(() -> service.add(3L, new CashInput(new BigDecimal(amount), TODAY, null, null)))
                    .isInstanceOfSatisfying(ForemenApiException.class, e -> {
                        assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                        assertThat(e.getMessageCode()).isEqualTo(ProformaCashPaymentService.AMOUNT_INVALID);
                    });
        }
        verify(cashDao, never()).save(any());
    }

    @Test
    void addRejectsFutureDate() {
        assertThatThrownBy(() -> service.add(3L,
                new CashInput(new BigDecimal("10.00"), TODAY.plusDays(1), null, null)))
                .isInstanceOfSatisfying(ForemenApiException.class,
                        e -> assertThat(e.getMessageCode()).isEqualTo(ProformaCashPaymentService.PAID_ON_FUTURE));
        // today itself is allowed
        assertThat(service.add(3L, new CashInput(new BigDecimal("10.00"), TODAY, null, null))).isNotNull();
    }

    @Test
    void addAboveRemainingIsConflictCarryingRemaining() {
        when(recompute.paidOf(5L)).thenReturn(new BigDecimal("70.00"));

        assertThatThrownBy(() -> service.add(3L, new CashInput(new BigDecimal("30.01"), TODAY, null, null)))
                .isInstanceOfSatisfying(ForemenApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getMessageCode()).isEqualTo(ProformaCashPaymentService.EXCEEDS_REMAINING);
                    assertThat(e.getMessageParams()).containsExactly(new BigDecimal("30.00"));
                });
        // exactly the remainder is accepted
        assertThat(service.add(3L, new CashInput(new BigDecimal("30.00"), TODAY, null, null))).isNotNull();
    }

    @Test
    void addIsRefusedForDraftCancelledPaidAndReleasedProformas() {
        for (ProformaStatus s : new ProformaStatus[] {ProformaStatus.DRAFT, ProformaStatus.CANCELLED,
                ProformaStatus.PAID}) {
            proforma.setStatus(s);
            assertThatThrownBy(() -> service.add(3L, new CashInput(new BigDecimal("1.00"), TODAY, null, null)))
                    .isInstanceOfSatisfying(ForemenApiException.class, e -> {
                        assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                        assertThat(e.getMessageCode()).isEqualTo(ProformaCashPaymentService.NOT_ISSUED);
                    });
        }
        proforma.setStatus(ProformaStatus.PARTIALLY_PAID);
        proforma.setReleasedAt(java.time.OffsetDateTime.now());
        assertThatThrownBy(() -> service.add(3L, new CashInput(new BigDecimal("1.00"), TODAY, null, null)))
                .isInstanceOfSatisfying(ForemenApiException.class,
                        e -> assertThat(e.getMessageCode()).isEqualTo(ProformaCashPaymentService.NOT_ISSUED));
        verify(recompute, never()).recompute(any());
    }

    @Test
    void roleOutsideManagerAdminFinancierIsForbidden() {
        for (String role : new String[] {"ROLE_BUYER", "ROLE_FOREMAN", "ROLE_CLIENT"}) {
            login(role);
            assertThatThrownBy(() -> service.add(3L, new CashInput(new BigDecimal("1.00"), TODAY, null, null)))
                    .isInstanceOfSatisfying(ForemenApiException.class,
                            e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        }
        verify(cashDao, never()).save(any());
    }

    @Test
    void financierAndAdminAreAllowed() {
        login("ROLE_FINANCIER");
        assertThat(service.add(3L, new CashInput(new BigDecimal("1.00"), TODAY, null, null))).isNotNull();
        login("ROLE_ADMIN");
        assertThat(service.add(3L, new CashInput(new BigDecimal("1.00"), TODAY, null, null))).isNotNull();
    }

    @Test
    void worksPaymentIsKindForbidden() {
        proforma.getPayment().setKind(ClientPaymentKind.WORKS);

        assertThatThrownBy(() -> service.add(3L, new CashInput(new BigDecimal("1.00"), TODAY, null, null)))
                .isInstanceOfSatisfying(ForemenApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(e.getMessageCode()).isEqualTo(ClientPaymentService.KIND_FORBIDDEN_KEY);
                });
    }

    @Test
    void projectOutsideMembershipIsNotFound() {
        when(access.allowedProjectIds(7L)).thenReturn(Set.of(1L));

        assertThatThrownBy(() -> service.add(3L, new CashInput(new BigDecimal("1.00"), TODAY, null, null)))
                .isInstanceOfSatisfying(ForemenApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void voidMarksRowRecordsReasonAuditsAndRecomputes() {
        ClientProformaCashPaymentEntity cash = cash(11L, "25.00");
        when(cashDao.findById(11L)).thenReturn(Optional.of(cash));

        var view = service.voidPayment(3L, 11L, "  wrong amount ");

        assertThat(view.voided()).isTrue();
        assertThat(view.voidReason()).isEqualTo("wrong amount");
        assertThat(cash.getVoidedAt()).isNotNull();
        assertThat(cash.getVoidedBy().getId()).isEqualTo(7L);
        var audit = org.mockito.ArgumentCaptor.forClass(AuditLogEntity.class);
        verify(auditDao).save(audit.capture());
        assertThat(audit.getValue().getOperation()).isEqualTo("UPDATE");
        assertThat(audit.getValue().getSnapshotBefore()).contains("\"voided\":false");
        assertThat(audit.getValue().getSnapshotAfter()).contains("\"voided\":true");
        verify(recompute).recompute(5L);
    }

    @Test
    void voidNeedsReasonAndRefusesSecondVoidOrForeignRow() {
        ClientProformaCashPaymentEntity cash = cash(11L, "25.00");
        when(cashDao.findById(11L)).thenReturn(Optional.of(cash));
        assertThatThrownBy(() -> service.voidPayment(3L, 11L, "  "))
                .isInstanceOfSatisfying(ForemenApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getMessageCode()).isEqualTo(ProformaCashPaymentService.VOID_REASON);
                });

        ClientProformaEntity other = new ClientProformaEntity();
        other.setId(99L);
        ClientProformaCashPaymentEntity foreign = cash(12L, "5.00");
        foreign.setProforma(other);
        when(cashDao.findById(12L)).thenReturn(Optional.of(foreign));
        assertThatThrownBy(() -> service.voidPayment(3L, 12L, "x"))
                .isInstanceOfSatisfying(ForemenApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));

        cash.setVoided(true);
        assertThatThrownBy(() -> service.voidPayment(3L, 11L, "x"))
                .isInstanceOfSatisfying(ForemenApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getMessageCode()).isEqualTo(ProformaCashPaymentService.ALREADY_VOIDED);
                });
        verify(recompute, never()).recompute(any());
    }

    @Test
    void voidOnReleasedProformaIsRefused() {
        ClientProformaCashPaymentEntity cash = cash(11L, "25.00");
        when(cashDao.findById(11L)).thenReturn(Optional.of(cash));
        proforma.setStatus(ProformaStatus.PAID);
        proforma.setReleasedAt(java.time.OffsetDateTime.now());

        assertThatThrownBy(() -> service.voidPayment(3L, 11L, "late"))
                .isInstanceOfSatisfying(ForemenApiException.class,
                        e -> assertThat(e.getMessageCode()).isEqualTo(ProformaCashPaymentService.NOT_ISSUED));
        assertThat(cash.isVoided()).isFalse();
    }

    private ClientProformaCashPaymentEntity cash(Long id, String amount) {
        ClientProformaCashPaymentEntity c = new ClientProformaCashPaymentEntity();
        c.setId(id);
        c.setProforma(proforma);
        c.setAmount(new BigDecimal(amount));
        c.setPaidOn(TODAY);
        return c;
    }

    private static void login(String authority) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("7", "n/a",
                java.util.List.of(new SimpleGrantedAuthority(authority))));
    }
}
