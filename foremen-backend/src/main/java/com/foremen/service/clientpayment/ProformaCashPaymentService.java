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

    /** Input of {@link #add}. */
    public record CashInput(BigDecimal amount, LocalDate paidOn, Long receivedByUserId, String note) {
    }

    /** One cash payment as the API returns it. */
    public record CashPaymentView(Long id, BigDecimal amount, LocalDate paidOn, Long receivedByUserId,
                                  String note, boolean voided, String voidReason) {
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
        cash = cashDao.save(cash);
        entityManager.flush();
        audit(cash, "CREATE", null);
        recompute.recompute(proforma.getId());
        return view(cash);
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
                c.getVoidReason());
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
