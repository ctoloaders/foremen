package com.foremen.service.clientpayment;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Set;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.foremen.dao.ClientPaymentDao;
import com.foremen.dao.ClientProformaCashPaymentDao;
import com.foremen.dao.model.ClientPaymentEntity;
import com.foremen.dao.model.ClientProformaCashPaymentEntity;
import com.foremen.dao.model.ClientProformaEntity;
import com.foremen.dao.model.UserEntity;
import com.foremen.dao.model.LinkKind;
import com.foremen.dao.model.SystemSource;
import com.foremen.service.EffectiveBankAccountResolver;
import com.foremen.service.bank.expected.ExpectedBankEntryService;
import com.foremen.service.bank.cash.CashDirection;
import com.foremen.service.bank.cash.CashLedgerService;
import com.foremen.service.bank.link.LinkRequest;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.audit.AuditLogDao;
import com.foremen.service.audit.AuditLogEntity;
import com.foremen.service.procurement.access.ProcurementProjectAccess;
import com.foremen.service.procurement.proforma.ProformaPaymentRecompute;
import com.foremen.service.procurement.proforma.ProformaStatus;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

/**
 * FOR-11-07 (R4.3, R4.4, R4.5, R11.3, R13.2): cash payments received against an issued materials proforma.
 *
 * <p>{@link #add} and {@link #voidPayment} work on the proforma row under a pessimistic lock, write the cash
 * row and an audit entry, then call {@link ProformaPaymentRecompute#recompute(Long)}, which derives the paid
 * amount ({@code Σ links + Σ non-void cash}), the status and, once, the release. Allowed roles: ADMIN,
 * MANAGER, FINANCIER; MATERIALS payments only. A paid (released) proforma accepts no further changes, so
 * positions are never un-released.
 */
@Service
public class ProformaCashPaymentService {

    public static final String EXCEEDS_REMAINING = "error.proforma.cash.exceedsRemaining";
    public static final String NOT_ISSUED = "error.proforma.cash.notIssued";
    public static final String VOID_REASON = "error.proforma.cash.voidReason";
    public static final String AMOUNT_INVALID = "error.proforma.cash.amountInvalid";
    public static final String PAID_ON_FUTURE = "error.proforma.cash.paidOnFuture";
    public static final String ALREADY_VOIDED = "error.proforma.cash.alreadyVoided";
    private static final String ENTITY_NOT_FOUND = "error.entity.not.found";
    private static final String ACCESS_DENIED = "error.access.denied";
    private static final Set<String> ALLOWED_ROLES = Set.of("ROLE_ADMIN", "ROLE_MANAGER", "ROLE_FINANCIER");
    private static final String ENTITY_CLASS = "ClientProformaCashPaymentEntity";
    private static final ObjectMapper AUDIT_MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private final ClientPaymentDao paymentDao;
    private final ClientProformaCashPaymentDao cashDao;
    private final ClientPaymentService paymentService;
    private final ClientPaymentAudienceResolver audienceResolver;
    private final ProcurementProjectAccess projectAccess;
    private final ProformaPaymentRecompute recompute;
    private final AuditLogDao auditLogDao;
    private final EntityManager entityManager;
    private final Clock clock;

    public ProformaCashPaymentService(ClientPaymentDao paymentDao, ClientProformaCashPaymentDao cashDao,
                                      ClientPaymentService paymentService,
                                      ClientPaymentAudienceResolver audienceResolver,
                                      ProcurementProjectAccess projectAccess, ProformaPaymentRecompute recompute,
                                      AuditLogDao auditLogDao, EntityManager entityManager, Clock clock) {
        this.paymentDao = paymentDao;
        this.cashDao = cashDao;
        this.paymentService = paymentService;
        this.audienceResolver = audienceResolver;
        this.projectAccess = projectAccess;
        this.recompute = recompute;
        this.auditLogDao = auditLogDao;
        this.entityManager = entityManager;
        this.clock = clock;
    }

    /** Input of {@link #add}; {@code cashAccountId} null → the default PLN cash account (FOR-11-07 R1 #1). */
    public record CashInput(BigDecimal amount, LocalDate paidOn, Long receivedByUserId, String note,
                            Long cashAccountId) {
        public CashInput(BigDecimal amount, LocalDate paidOn, Long receivedByUserId, String note) {
            this(amount, paidOn, receivedByUserId, note, null);
        }
    }

    /** Cash ledger, set by the container (setter injection keeps the constructor of the existing tests). */
    private CashLedgerService cashLedger;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setCashLedger(@org.springframework.context.annotation.Lazy CashLedgerService cashLedger) {
        this.cashLedger = cashLedger;
    }

    /** FOR-11-07 bug-report R2 #5: expected bank line writer and the payee account resolver. */
    private ExpectedBankEntryService expectedBank;
    private EffectiveBankAccountResolver bankAccountResolver;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setExpectedBank(@org.springframework.context.annotation.Lazy ExpectedBankEntryService expectedBank,
                         EffectiveBankAccountResolver bankAccountResolver) {
        this.expectedBank = expectedBank;
        this.bankAccountResolver = bankAccountResolver;
    }

    /** Payment method of a {@link CashPaymentView}: cash in hand. */
    public static final String METHOD_CASH = "CASH";
    /** Payment method: confirmed by the user, the bank line is expected on a later banking day. */
    public static final String METHOD_BANK_EXPECTED = "BANK_EXPECTED";

    /** Input of {@link #addExpectedBank}; {@code bankAccountId} null → the account of the payee IBAN. */
    public record ExpectedBankInput(BigDecimal amount, LocalDate paidOn, Long bankAccountId, String note) {
    }

    /** One cash payment as the API returns it. */
    public record CashPaymentView(Long id, BigDecimal amount, LocalDate paidOn, Long receivedByUserId,
                                  String note, boolean voided, String voidReason, String method) {
    }

    @Transactional
    public CashPaymentView add(Long paymentId, CashInput input) {
        ClientProformaEntity proforma = lockProforma(paymentId);
        if (input == null || input.amount() == null || input.amount().signum() <= 0
                || input.amount().scale() > 2) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, AMOUNT_INVALID);
        }
        if (input.paidOn() == null || input.paidOn().isAfter(LocalDate.now(clock))) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, PAID_ON_FUTURE);
        }
        requireOpen(proforma);
        BigDecimal remaining = proforma.getTotalGross().subtract(recompute.paidOf(proforma.getId()));
        if (input.amount().compareTo(remaining) > 0) {
            throw new ForemenApiException(HttpStatus.CONFLICT, EXCEEDS_REMAINING, remaining);
        }
        Long receiver = input.receivedByUserId() != null ? input.receivedByUserId() : currentUserId();
        ClientProformaCashPaymentEntity cash = new ClientProformaCashPaymentEntity();
        cash.setProforma(proforma);
        cash.setAmount(input.amount());
        cash.setPaidOn(input.paidOn());
        cash.setReceivedBy(receiver == null ? null : entityManager.getReference(UserEntity.class, receiver));
        cash.setNote(blankToNull(input.note()));
        // FOR-11-07 bug-report R1 #1: the cash goes to the cash ledger as a SYSTEM income linked to the proforma;
        // the payment then counts through that link, not through the cash sum.
        cash.setLedgerLinked(cashLedger != null);
        cash = cashDao.save(cash);
        entityManager.flush();
        audit(cash, "CREATE", null);
        if (cashLedger != null) {
            UserEntity client = projectClient(proforma);
            cashLedger.recordSystemEntry(new CashLedgerService.SystemEntry(
                    SystemSource.PROFORMA_CASH, cash.getId(), input.cashAccountId(), CashLedgerService.DEFAULT_CURRENCY,
                    input.amount(), input.paidOn(), client == null ? null : client.getName(), proforma.getNumber(),
                    LinkRequest.of(LinkKind.PROFORMA_PAYMENT, input.amount()).withClientProforma(proforma.getId()),
                    CashDirection.INCOME, client == null ? null : client.getId(), receiver));
        }
        recompute.recompute(proforma.getId());
        return view(cash);
    }

    /**
     * FOR-11-07 bug-report R2 #5: the client confirmed a bank transfer today, the bank line will show on a later
     * banking day. Writes an EXPECTED ledger line linked to the proforma (it counts as paid at once); the next bank
     * import adopts the line instead of creating a duplicate.
     */
    @Transactional
    public CashPaymentView addExpectedBank(Long paymentId, ExpectedBankInput input) {
        ClientProformaEntity proforma = lockProforma(paymentId);
        if (input == null || input.amount() == null || input.amount().signum() <= 0
                || input.amount().scale() > 2) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, AMOUNT_INVALID);
        }
        if (input.paidOn() == null || input.paidOn().isAfter(LocalDate.now(clock))) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, PAID_ON_FUTURE);
        }
        requireOpen(proforma);
        BigDecimal remaining = proforma.getTotalGross().subtract(recompute.paidOf(proforma.getId()));
        if (input.amount().compareTo(remaining) > 0) {
            throw new ForemenApiException(HttpStatus.CONFLICT, EXCEEDS_REMAINING, remaining);
        }
        if (expectedBank == null) {
            throw new ForemenApiException(HttpStatus.CONFLICT, NOT_ISSUED);
        }
        ClientProformaCashPaymentEntity payment = new ClientProformaCashPaymentEntity();
        payment.setProforma(proforma);
        payment.setAmount(input.amount());
        payment.setPaidOn(input.paidOn());
        payment.setNote(blankToNull(input.note()));
        payment.setMethod(METHOD_BANK_EXPECTED);
        payment.setLedgerLinked(true);
        payment = cashDao.save(payment);
        entityManager.flush();
        audit(payment, "CREATE", null);
        UserEntity client = projectClient(proforma);
        String payee = bankAccountResolver == null ? null : bankAccountResolver.forProject(proforma.getProject());
        expectedBank.record(new ExpectedBankEntryService.Entry(payment.getId(), input.bankAccountId(), payee,
                input.amount(), input.paidOn(), client == null ? null : client.getName(), proforma.getNumber(),
                LinkRequest.of(LinkKind.PROFORMA_PAYMENT, input.amount()).withClientProforma(proforma.getId()),
                client == null ? null : client.getId()));
        recompute.recompute(proforma.getId());
        return view(payment);
    }

    /** The first client member of the proforma's project (the payer of its cash), or null. */
    private UserEntity projectClient(ClientProformaEntity proforma) {
        if (proforma.getProject() == null) {
            return null;
        }
        List<UserEntity> clients = entityManager.createQuery(
                "select u from ProjectMemberEntity m join m.user u join m.projectRole r "
                        + "where m.projectId = :projectId and r.code = 'CLIENT' order by m.id", UserEntity.class)
                .setParameter("projectId", proforma.getProject().getId())
                .setMaxResults(1)
                .getResultList();
        return clients.isEmpty() ? null : clients.get(0);
    }

    @Transactional
    public CashPaymentView voidPayment(Long paymentId, Long cashId, String reason) {
        ClientProformaEntity proforma = lockProforma(paymentId);
        if (reason == null || reason.isBlank()) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, VOID_REASON);
        }
        ClientProformaCashPaymentEntity cash = cashId == null ? null : cashDao.findById(cashId).orElse(null);
        if (cash == null || !proforma.getId().equals(cash.getProforma().getId())) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, ENTITY_NOT_FOUND, cashId);
        }
        if (cash.isVoided()) {
            throw new ForemenApiException(HttpStatus.CONFLICT, ALREADY_VOIDED);
        }
        requireOpen(proforma);
        String before = snapshot(cash);
        Long userId = currentUserId();
        cash.setVoided(true);
        cash.setVoidReason(reason.trim());
        cash.setVoidedBy(userId == null ? null : entityManager.getReference(UserEntity.class, userId));
        cash.setVoidedAt(OffsetDateTime.now(clock));
        cashDao.save(cash);
        entityManager.flush();
        if (METHOD_BANK_EXPECTED.equals(cash.getMethod())) {
            // R2 #5: the expected bank line leaves the ledger with its link (nothing when it was adopted).
            if (expectedBank != null) {
                expectedBank.delete(cash.getId());
            }
        } else if (cash.isLedgerLinked() && cashLedger != null) {
            // R1 #1: the voided cash leaves the cash ledger with its link.
            cashLedger.deleteSystemEntry(SystemSource.PROFORMA_CASH, cash.getId());
        }
        audit(cash, "UPDATE", before);
        recompute.recompute(proforma.getId());
        return view(cash);
    }

    /** Cash payments (voided ones included) of a proforma, oldest first; for the by-id read. */
    @Transactional(readOnly = true)
    public List<CashPaymentView> listByProformaId(Long proformaId) {
        return cashDao.findByProformaId(proformaId).stream().map(ProformaCashPaymentService::view).toList();
    }

    // ------------------------------------------------------------------ internals

    /** Authorizes the caller (R13.2) and returns the proforma of the payment, row-locked. */
    private ClientProformaEntity lockProforma(Long paymentId) {
        paymentService.requireStaff();
        if (!hasAnyAuthority(ALLOWED_ROLES)) {
            throw new ForemenApiException(HttpStatus.FORBIDDEN, ACCESS_DENIED);
        }
        ClientPaymentEntity payment = paymentId == null ? null : paymentDao.findById(paymentId).orElse(null);
        if (payment == null || payment.getProject() == null) {
            throw notFound(paymentId);
        }
        if (!hasAnyAuthority(Set.of("ROLE_ADMIN"))) {
            Set<Long> allowed = projectAccess.allowedProjectIds(currentUserId());
            if (allowed == null || !allowed.contains(payment.getProject().getId())) {
                throw notFound(paymentId);
            }
        }
        if (!ClientPaymentAssembler.isVisible(payment, audienceResolver.visibility())) {
            throw notFound(paymentId);
        }
        if (payment.getKind() != ClientPaymentKind.MATERIALS || payment.getProforma() == null) {
            throw new ForemenApiException(HttpStatus.FORBIDDEN, ClientPaymentService.KIND_FORBIDDEN_KEY);
        }
        return entityManager.find(ClientProformaEntity.class, payment.getProforma().getId(),
                LockModeType.PESSIMISTIC_WRITE);
    }

    private static void requireOpen(ClientProformaEntity proforma) {
        ProformaStatus status = proforma.getStatus();
        if ((status != ProformaStatus.ISSUED && status != ProformaStatus.PARTIALLY_PAID)
                || proforma.getReleasedAt() != null) {
            throw new ForemenApiException(HttpStatus.CONFLICT, NOT_ISSUED);
        }
    }

    private void audit(ClientProformaCashPaymentEntity cash, String operation, String before) {
        AuditLogEntity log = new AuditLogEntity();
        log.setEntityClass(ENTITY_CLASS);
        log.setEntityId(cash.getId());
        log.setOperation(operation);
        log.setPerformedBy(performer());
        log.setPerformedAt(LocalDateTime.now(clock));
        log.setSnapshotBefore(before);
        log.setSnapshotAfter(snapshot(cash));
        auditLogDao.save(log);
    }

    private static String snapshot(ClientProformaCashPaymentEntity c) {
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("id", c.getId());
        snap.put("proformaId", c.getProforma() == null ? null : c.getProforma().getId());
        snap.put("amount", c.getAmount());
        snap.put("paidOn", c.getPaidOn());
        snap.put("receivedByUserId", c.getReceivedBy() == null ? null : c.getReceivedBy().getId());
        snap.put("note", c.getNote());
        snap.put("voided", c.isVoided());
        snap.put("voidReason", c.getVoidReason());
        try {
            return AUDIT_MAPPER.writeValueAsString(snap);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize cash payment audit snapshot", e);
        }
    }

    private static CashPaymentView view(ClientProformaCashPaymentEntity c) {
        return new CashPaymentView(c.getId(), c.getAmount(), c.getPaidOn(),
                c.getReceivedBy() == null ? null : c.getReceivedBy().getId(), c.getNote(), c.isVoided(),
                c.getVoidReason(), c.getMethod());
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static ForemenApiException notFound(Long id) {
        return new ForemenApiException(HttpStatus.NOT_FOUND, ClientPaymentService.NOT_FOUND_KEY, id);
    }

    private static Authentication auth() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        return a != null && a.isAuthenticated() ? a : null;
    }

    private static boolean hasAnyAuthority(Set<String> authorities) {
        Authentication a = auth();
        if (a == null) {
            return false;
        }
        for (GrantedAuthority ga : a.getAuthorities()) {
            if (authorities.contains(ga.getAuthority())) {
                return true;
            }
        }
        return false;
    }

    private static String performer() {
        Authentication a = auth();
        return a == null ? "SYSTEM" : a.getName();
    }

    private static Long currentUserId() {
        Authentication a = auth();
        if (a == null) {
            return null;
        }
        try {
            return Long.parseLong(a.getName().trim());
        } catch (RuntimeException e) {
            return null;
        }
    }
}
