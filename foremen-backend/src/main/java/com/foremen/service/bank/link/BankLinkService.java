package com.foremen.service.bank.link;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.dao.BankAccountDao;
import com.foremen.dao.BankTransactionDao;
import com.foremen.dao.BankTransactionLinkDao;
import com.foremen.dao.BankTransactionSuggestionDao;
import com.foremen.dao.ClientProformaDao;
import com.foremen.dao.ExternalOrderDao;
import com.foremen.dao.ExternalOrderLineDao;
import com.foremen.dao.PaymentScheduleDao;
import com.foremen.dao.ProcurementDocumentDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.UnplannedExpenseCategoryDao;
import com.foremen.dao.WorkerPayoutDao;
import com.foremen.dao.model.BankAccountEntity;
import com.foremen.dao.model.BankTransactionEntity;
import com.foremen.dao.model.BankTransactionLinkEntity;
import com.foremen.dao.model.BankTransactionSuggestionEntity;
import com.foremen.dao.model.BankTxnStatus;
import com.foremen.dao.model.ClientPaymentEntity;
import com.foremen.dao.model.ClientProformaEntity;
import com.foremen.service.clientpayment.ClientPaymentKind;
import com.foremen.dao.model.DetectionSource;
import com.foremen.dao.model.ExternalOrderEntity;
import com.foremen.dao.model.ExternalOrderLineEntity;
import com.foremen.dao.model.LedgerOrigin;
import com.foremen.dao.model.LinkKind;
import com.foremen.dao.model.PaymentChannel;
import com.foremen.dao.model.LinkStatus;
import com.foremen.dao.model.PaymentScheduleEntity;
import com.foremen.dao.model.PayoutStatus;
import com.foremen.dao.model.ProcurementDocumentEntity;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.SuggestionStatus;
import com.foremen.dao.model.UnplannedExpenseCategoryEntity;
import com.foremen.dao.model.WorkerPayoutEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.bank.detect.ClassificationInput;
import com.foremen.service.bank.detect.ClassifierAnswerValidator;
import com.foremen.service.bank.detect.MatchCandidate;
import com.foremen.service.procurement.externalorder.ExternalOrderMath;
import com.foremen.service.procurement.externalorder.ExternalOrderStatus;
import com.foremen.service.procurement.externalorder.PaidSource;
import com.foremen.service.procurement.proforma.ProformaStatus;
import com.foremen.service.payroll.WorkerPayoutService;
import com.foremen.service.payroll.dto.CreatePayoutRequest;
import com.foremen.service.payroll.dto.WorkerPayoutDto;

import jakarta.persistence.EntityManager;

/**
 * FOR-07-04 (Requirements 13, 16, 17; design §Links and effects) — every link / suggestion / ignore
 * mutation of a ledger line (bank or cash). Each public method is one database transaction that
 * validates, writes the link, runs {@link LinkEffects}, audits, learns the counterparty rule (BANK_FEED
 * only) and refreshes the {@code link_status} cache through {@link LinkStatusDeriver}.
 *
 * <p>Validation order for a new link (domain errors, never the deriver's {@code IllegalArgumentException}):
 * <ol>
 *   <li>line linkable: not ignored ({@link #TRANSACTION_IGNORED}), {@code POSTED} ({@link #NOT_POSTED});</li>
 *   <li>kind present and allowed for the direction ({@link #KIND_DIRECTION}, R13.2);</li>
 *   <li>required target present ({@link #TARGET_REQUIRED}) and existing ({@link #NOT_FOUND}) (R13.3);</li>
 *   <li>amount {@code > 0} ({@link #AMOUNT_INVALID});</li>
 *   <li>Σ line links ≤ |amount| ({@link #OVER_ALLOCATED}, R13.4);</li>
 *   <li>{@code PLANNED} payout: amount = payout amount ({@link #PAYOUT_AMOUNT_MISMATCH}, R16.1);</li>
 *   <li>Σ payout links ≤ payout amount, Σ document links ≤ known document total
 *       ({@link #TARGET_OVER_LINKED}, R13.6).</li>
 * </ol>
 *
 * <p><b>Locked</b> (R16.7, Property 9): a link is locked iff its {@code payment_transaction_id} is set,
 * i.e. its client payment was recorded and reconciled through FOR-06-07. A locked link is never replaced
 * or removed ({@link #LOCKED}); a line with a locked link therefore can neither be ignored (it has
 * links) nor have that link deleted with the line ({@link #hasLockedLinks} for the cash ledger).
 */
@Service
public class BankLinkService {

    private static final Logger log = LoggerFactory.getLogger(BankLinkService.class);

    static final String NOT_FOUND = "error.entity.not.found";
    /** 400 — the kind does not fit the line direction (R13.2). */
    public static final String KIND_DIRECTION = "error.bank.link.kindDirection";
    /** 400 — Σ link amounts would exceed |amount| (R13.4). */
    public static final String OVER_ALLOCATED = "error.bank.link.overAllocated";
    /** 409 — the payout / document would be linked beyond its amount (R13.6). */
    public static final String TARGET_OVER_LINKED = "error.bank.link.targetOverLinked";
    /** 409 — a PLANNED payout must be linked with exactly its amount (R16.1). */
    public static final String PAYOUT_AMOUNT_MISMATCH = "error.bank.link.payoutAmountMismatch";
    /** 409 — the link is locked by a reconciled client payment (R16.7). */
    public static final String LOCKED = "error.bank.link.locked";
    /** 400 — the kind or its required target is missing (R13.3). */
    public static final String TARGET_REQUIRED = "error.bank.link.targetRequired";
    /** 400 — the link amount is not positive. */
    public static final String AMOUNT_INVALID = "error.bank.link.amountInvalid";
    /** 409 — the line is ignored; un-ignore it first. */
    public static final String TRANSACTION_IGNORED = "error.bank.link.transactionIgnored";
    /** 409 — PENDING lines cannot be linked (they are replaced on the next fetch). */
    public static final String NOT_POSTED = "error.bank.link.notPosted";
    /** 409 — links must be removed before ignoring (R17.5). */
    public static final String IGNORE_HAS_LINKS = "error.bank.ignore.hasLinks";
    /** 400 — ignoring requires a reason (R17.5). */
    public static final String IGNORE_REASON_REQUIRED = "error.bank.ignore.reasonRequired";
    /** 409 — the line currency is not PLN, proformas and external orders are PLN only (FOR-11-03 R7.4). */
    public static final String CURRENCY_MISMATCH = "error.bank.link.currencyMismatch";
    /** 409 — the proforma is not {@code ISSUED} / {@code PARTIALLY_PAID} (FOR-11-03 R7.4). */
    public static final String PROFORMA_NOT_LINKABLE = "error.proforma.link.notLinkable";
    /** 409 — the external order is neither {@code SENT_FOR_PAYMENT} nor financier-paid (FOR-11-03 R7.5). */
    public static final String EXTERNAL_ORDER_NOT_LINKABLE = "error.externalOrder.link.notLinkable";
    /** 409 — the suggestion is no longer OPEN. */
    public static final String SUGGESTION_NOT_OPEN = "error.bank.suggestion.notOpen";

    private static final int RATIONALE_MAX = 300;

    private final BankTransactionDao transactionDao;
    private final BankTransactionLinkDao linkDao;
    private final BankTransactionSuggestionDao suggestionDao;
    private final WorkerPayoutDao workerPayoutDao;
    private final ProcurementDocumentDao procurementDocumentDao;
    private final PaymentScheduleDao paymentScheduleDao;
    private final ProjectDao projectDao;
    private final UnplannedExpenseCategoryDao categoryDao;
    private final BankAccountDao bankAccountDao;
    private final ClientProformaDao clientProformaDao;
    private final ExternalOrderDao externalOrderDao;
    private final ExternalOrderLineDao externalOrderLineDao;
    private final WorkerPayoutService workerPayoutService;
    private final LinkEffects effects;
    private final CounterpartyRuleService ruleService;
    private final BankLedgerAudit audit;
    private final EntityManager entityManager;

    /** FOR-11-07b bug-report R1 #7: PLN conversion of foreign-currency proforma / order payments (optional). */
    private com.foremen.service.bank.fx.NbpExchangeRateService fxService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setFxService(com.foremen.service.bank.fx.NbpExchangeRateService fxService) {
        this.fxService = fxService;
    }

    @SuppressWarnings("java:S107")
    public BankLinkService(BankTransactionDao transactionDao, BankTransactionLinkDao linkDao,
                           BankTransactionSuggestionDao suggestionDao, WorkerPayoutDao workerPayoutDao,
                           ProcurementDocumentDao procurementDocumentDao, PaymentScheduleDao paymentScheduleDao,
                           ProjectDao projectDao, UnplannedExpenseCategoryDao categoryDao,
                           BankAccountDao bankAccountDao, WorkerPayoutService workerPayoutService,
                           LinkEffects effects, CounterpartyRuleService ruleService, BankLedgerAudit audit,
                           EntityManager entityManager, ClientProformaDao clientProformaDao,
                           ExternalOrderDao externalOrderDao, ExternalOrderLineDao externalOrderLineDao) {
        this.transactionDao = transactionDao;
        this.linkDao = linkDao;
        this.suggestionDao = suggestionDao;
        this.workerPayoutDao = workerPayoutDao;
        this.procurementDocumentDao = procurementDocumentDao;
        this.paymentScheduleDao = paymentScheduleDao;
        this.projectDao = projectDao;
        this.categoryDao = categoryDao;
        this.bankAccountDao = bankAccountDao;
        this.workerPayoutService = workerPayoutService;
        this.effects = effects;
        this.ruleService = ruleService;
        this.audit = audit;
        this.entityManager = entityManager;
        this.clientProformaDao = clientProformaDao;
        this.externalOrderDao = externalOrderDao;
        this.externalOrderLineDao = externalOrderLineDao;
    }

    // ============================================================================================
    // Detection API (6.8)
    // ============================================================================================

    /**
     * Auto-applies a matcher candidate: a {@code RULE} link with {@code confidence = score} and
     * {@code confirmed_at = null}, plus its effects. Nothing is learned. When the candidate does not
     * validate against the current state (e.g. the target got linked meanwhile) nothing is written and
     * the result is empty, so detection can fall back to suggestions without failing its transaction.
     */
    @Transactional
    public Optional<LinkOutcome> applyAuto(Long transactionId, MatchCandidate candidate) {
        BankTransactionEntity txn = findTxn(transactionId);
        Resolved resolved;
        try {
            assertLinkable(txn);
            resolved = resolve(txn, LinkRequest.fromCandidate(candidate));
        } catch (ForemenApiException e) {
            log.info("Auto-link skipped for bank transaction {}: {}", transactionId, e.getMessage());
            return Optional.empty();
        }
        BankTransactionLinkEntity link = persist(txn, resolved, DetectionSource.RULE,
                confidence(candidate.score()), false);
        return Optional.of(new LinkOutcome(txn.getId(), link.getId(), refresh(txn), false));
    }

    /**
     * Replaces the line's {@code OPEN} suggestions ({@code SUPERSEDED}) with {@code drafts} (ranked in
     * order). Drafts that do not validate (direction, missing target) are skipped.
     *
     * @return the stored suggestions
     */
    @Transactional
    public List<BankTransactionSuggestionEntity> replaceSuggestions(Long transactionId, List<SuggestionDraft> drafts) {
        BankTransactionEntity txn = findTxn(transactionId);
        supersedeOpen(txn.getId(), null);
        List<BankTransactionSuggestionEntity> saved = storeSuggestions(txn, drafts, 1);
        refresh(txn);
        return saved;
    }

    /**
     * Appends {@code drafts} after the line's {@code OPEN} suggestions (e.g. the AI suggestion ranked
     * after the rule ones) without superseding them.
     */
    @Transactional
    public List<BankTransactionSuggestionEntity> appendSuggestions(Long transactionId, List<SuggestionDraft> drafts) {
        BankTransactionEntity txn = findTxn(transactionId);
        int nextRank = suggestionDao.findByTransactionIdAndStatusOrderByRankAsc(txn.getId(), SuggestionStatus.OPEN)
                .stream().mapToInt(BankTransactionSuggestionEntity::getRank).max().orElse(0) + 1;
        List<BankTransactionSuggestionEntity> saved = storeSuggestions(txn, drafts, nextRank);
        refresh(txn);
        return saved;
    }

    /** Supersedes every {@code OPEN} suggestion of the line ({@code rerunDetection}). */
    @Transactional
    public LinkOutcome clearOpenSuggestions(Long transactionId) {
        BankTransactionEntity txn = findTxn(transactionId);
        supersedeOpen(txn.getId(), null);
        return new LinkOutcome(txn.getId(), null, refresh(txn), false);
    }

    // ============================================================================================
    // User operations (R17.1)
    // ============================================================================================

    /**
     * Confirms an {@code OPEN} suggestion: a link with the suggestion's {@code source} / confidence,
     * {@code confirmed_*} set; the suggestion {@code CONFIRMED}, the line's other open suggestions
     * {@code SUPERSEDED}; effects; rule learning when {@code remember} (BANK_FEED only).
     */
    @Transactional
    public LinkOutcome confirmSuggestion(Long suggestionId, boolean remember) {
        BankTransactionSuggestionEntity sug = suggestionDao.findById(suggestionId).orElseThrow(BankLinkService::notFound);
        if (sug.getStatus() != SuggestionStatus.OPEN) {
            throw new ForemenApiException(HttpStatus.CONFLICT, SUGGESTION_NOT_OPEN);
        }
        BankTransactionEntity txn = sug.getTransaction();
        assertLinkable(txn);
        Resolved resolved = resolve(txn, toRequest(sug));
        BankTransactionLinkEntity link = persist(txn, resolved, sug.getSource(), sug.getConfidence(), true);
        sug.setStatus(SuggestionStatus.CONFIRMED);
        suggestionDao.save(sug);
        supersedeOpen(txn.getId(), sug.getId());
        learn(txn, link, remember);
        return new LinkOutcome(txn.getId(), link.getId(), refresh(txn), false);
    }

    /**
     * Confirms the unconfirmed automatic links of a line ({@code AUTO_LINKED → LINKED}) and marks the
     * line reviewed; learns the rule of each confirmed link when {@code remember} (BANK_FEED only).
     */
    @Transactional
    public LinkOutcome confirmAuto(Long transactionId, boolean remember) {
        BankTransactionEntity txn = findTxn(transactionId);
        String user = BankLedgerAudit.currentUser();
        OffsetDateTime now = OffsetDateTime.now();
        for (BankTransactionLinkEntity link : linkDao.findByTransactionIdOrderByIdAsc(txn.getId())) {
            if (link.getConfirmedAt() != null) {
                continue;
            }
            Map<String, Object> before = BankLedgerAudit.linkSnapshot(link);
            link.setConfirmedAt(now);
            link.setConfirmedBy(user);
            linkDao.save(link);
            audit.write(BankTransactionLinkEntity.class, link.getId(), "CONFIRM", before,
                    BankLedgerAudit.linkSnapshot(link));
            learn(txn, link, remember);
        }
        txn.setReviewedAt(now);
        txn.setReviewedBy(user);
        return new LinkOutcome(txn.getId(), null, refresh(txn), false);
    }

    /** {@code OPEN → REJECTED}; no side effects. */
    @Transactional
    public LinkOutcome rejectSuggestion(Long suggestionId) {
        BankTransactionSuggestionEntity sug = suggestionDao.findById(suggestionId).orElseThrow(BankLinkService::notFound);
        if (sug.getStatus() != SuggestionStatus.OPEN) {
            throw new ForemenApiException(HttpStatus.CONFLICT, SUGGESTION_NOT_OPEN);
        }
        sug.setStatus(SuggestionStatus.REJECTED);
        suggestionDao.save(sug);
        audit.write(BankTransactionSuggestionEntity.class, sug.getId(), "REJECT", null,
                Map.of("transactionId", sug.getTransaction().getId(), "kind", sug.getKind().name()));
        BankTransactionEntity txn = sug.getTransaction();
        return new LinkOutcome(txn.getId(), null, refresh(txn), false);
    }

    /**
     * Creates a {@code MANUAL} (confirmed) link — also the entry point for cash lines (6.12: manual
     * entries, payout / procurement cash hooks). Effects run as for bank lines with the line's channel;
     * the rule is learned when {@code remember} and the line is {@code BANK_FEED}.
     */
    @Transactional
    public LinkOutcome createLink(Long transactionId, LinkRequest request, boolean remember) {
        BankTransactionEntity txn = findTxn(transactionId);
        assertLinkable(txn);
        Resolved resolved = resolve(txn, request);
        BankTransactionLinkEntity link = persist(txn, resolved, DetectionSource.MANUAL, null, true);
        learn(txn, link, remember);
        supersedeIfFullyAllocated(txn);
        return new LinkOutcome(txn.getId(), link.getId(), refresh(txn), false);
    }

    /**
     * Saves several manual links in one transaction. When {@code replaceUnlocked} is set, every unlocked
     * link of the line is removed first (a locked client-payment link stays) and the new set is what the
     * line is linked to. The sum still cannot exceed the line ({@link #OVER_ALLOCATED}).
     */
    @Transactional
    public LinkOutcome allocate(Long transactionId, List<LinkRequest> requests, boolean replaceUnlocked,
                                boolean remember) {
        if (requests == null || requests.isEmpty()) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, "error.invalid.field.name", "links");
        }
        BankTransactionEntity txn = findTxn(transactionId);
        assertLinkable(txn);
        boolean warn = false;
        if (replaceUnlocked) {
            List<BankTransactionLinkEntity> existing = linkDao.findByTransactionIdOrderByIdAsc(txn.getId());
            List<BankTransactionLinkEntity> removed = new ArrayList<>();
            for (BankTransactionLinkEntity link : existing) {
                if (LinkEffects.isLocked(link)) {
                    continue;
                }
                warn |= staysPaid(link);
                Map<String, Object> before = BankLedgerAudit.linkSnapshot(link);
                linkDao.delete(link);
                audit.write(BankTransactionLinkEntity.class, link.getId(), "DELETE", before, null);
                removed.add(link);
            }
            entityManager.flush();
            removed.forEach(effects::onRemoved);
        }
        LinkOutcome last = null;
        for (LinkRequest request : requests) {
            last = createLink(transactionId, request, remember);
            warn |= last.payoutStaysPaid();
        }
        return new LinkOutcome(txn.getId(), last == null ? null : last.linkId(), last == null ? refresh(txn) : last.linkStatus(), warn);
    }

    /**
     * Override (R17.1): rejects a locked link; otherwise removes it (no inverse effect — a paid payout
     * stays {@code PAID}) and creates the new {@code MANUAL} link in the same transaction. A failing new
     * link rolls the removal back.
     */
    @Transactional
    public LinkOutcome replaceLink(Long linkId, LinkRequest request, boolean remember) {
        BankTransactionLinkEntity old = linkDao.findById(linkId).orElseThrow(BankLinkService::notFound);
        assertUnlocked(old);
        BankTransactionEntity txn = old.getTransaction();
        assertLinkable(txn);
        Map<String, Object> before = BankLedgerAudit.linkSnapshot(old);
        boolean paidPayout = staysPaid(old);
        Long oldPayoutId = old.getWorkerPayout() == null ? null : old.getWorkerPayout().getId();
        // Validate the new link as if the old one were gone, before touching anything.
        resolve(txn, request, old);
        linkDao.delete(old);
        entityManager.flush();
        effects.onRemoved(old);

        Resolved resolved = resolve(txn, request);
        BankTransactionLinkEntity link = persistWithoutAudit(txn, resolved, DetectionSource.MANUAL, null, true);
        audit.write(BankTransactionLinkEntity.class, link.getId(), "REPLACE", before,
                BankLedgerAudit.linkSnapshot(link));
        learn(txn, link, remember);
        supersedeIfFullyAllocated(txn);
        boolean warn = paidPayout && !(link.getWorkerPayout() != null
                && link.getWorkerPayout().getId().equals(oldPayoutId));
        return new LinkOutcome(txn.getId(), link.getId(), refresh(txn), warn);
    }

    /** Removes an unlocked link; a paid payout stays {@code PAID} (warning flag, R16.8). */
    @Transactional
    public LinkOutcome removeLink(Long linkId) {
        BankTransactionLinkEntity link = linkDao.findById(linkId).orElseThrow(BankLinkService::notFound);
        assertUnlocked(link);
        BankTransactionEntity txn = link.getTransaction();
        boolean warn = staysPaid(link);
        Map<String, Object> before = BankLedgerAudit.linkSnapshot(link);
        linkDao.delete(link);
        entityManager.flush();
        effects.onRemoved(link);
        audit.write(BankTransactionLinkEntity.class, linkId, "DELETE", before, null);
        return new LinkOutcome(txn.getId(), null, refresh(txn), warn);
    }

    /** Marks the line {@code IGNORED} with a reason; it must carry no links (R17.5). Idempotent. */
    @Transactional
    public LinkOutcome ignore(Long transactionId, String reason) {
        BankTransactionEntity txn = findTxn(transactionId);
        if (reason == null || reason.isBlank()) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, IGNORE_REASON_REQUIRED);
        }
        if (!linkDao.findByTransactionIdOrderByIdAsc(txn.getId()).isEmpty()) {
            throw new ForemenApiException(HttpStatus.CONFLICT, IGNORE_HAS_LINKS);
        }
        Map<String, Object> before = ignoreSnapshot(txn);
        txn.setIgnoredReason(reason.trim());
        txn.setIgnoredBy(BankLedgerAudit.currentUser());
        txn.setIgnoredAt(OffsetDateTime.now());
        audit.write(BankTransactionEntity.class, txn.getId(), "IGNORE", before, ignoreSnapshot(txn));
        return new LinkOutcome(txn.getId(), null, refresh(txn), false);
    }

    /** Clears the ignored mark. Idempotent. */
    @Transactional
    public LinkOutcome unignore(Long transactionId) {
        BankTransactionEntity txn = findTxn(transactionId);
        if (txn.getIgnoredReason() != null) {
            Map<String, Object> before = ignoreSnapshot(txn);
            txn.setIgnoredReason(null);
            txn.setIgnoredBy(null);
            txn.setIgnoredAt(null);
            audit.write(BankTransactionEntity.class, txn.getId(), "UNIGNORE", before, ignoreSnapshot(txn));
        }
        return new LinkOutcome(txn.getId(), null, refresh(txn), false);
    }

    /**
     * "Create payout from ledger line" (R16.2): creates a payout through the existing FOR-07-06 create
     * flow ({@code payoutDate = bookingDate}, period = the booking month, {@code amount = |link amount|},
     * channel = the line's channel, note {@code bank-txn:{id}}), marks it {@code PAID} from the ledger
     * and links it — all in one transaction.
     *
     * @param amount the payout / link amount; {@code null} → the line's unallocated remainder
     * @param note   the link note, may be {@code null}
     */
    @Transactional
    public LinkOutcome createPayoutFromLine(Long transactionId, Long workerId, BigDecimal amount, String note,
                                            boolean remember) {
        BankTransactionEntity txn = findTxn(transactionId);
        assertLinkable(txn);
        assertKindAllowed(txn, LinkKind.WORKER_PAYOUT);
        if (workerId == null) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, TARGET_REQUIRED);
        }
        BigDecimal remaining = lineRemainder(txn);
        BigDecimal value = amount == null ? remaining : scale(amount);
        assertAmount(value);
        if (value.compareTo(remaining) > 0) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, OVER_ALLOCATED);
        }
        LocalDate booking = txn.getBookingDate();
        Long cashAccountId = txn.getAccount() == null ? null : txn.getAccount().getId();
        WorkerPayoutDto payout = workerPayoutService.create(new CreatePayoutRequest(
                workerId, booking, booking.withDayOfMonth(1), booking.withDayOfMonth(booking.lengthOfMonth()),
                LinkEffects.payoutChannel(txn.getChannel()), value, "bank-txn:" + txn.getId(),
                LinkEffects.payoutChannel(txn.getChannel()) == PaymentChannel.CASH ? cashAccountId : null));
        LinkRequest req = LinkRequest.of(LinkKind.WORKER_PAYOUT, value).withWorkerPayout(payout.id()).withNote(note);
        Resolved resolved = resolve(txn, req);
        BankTransactionLinkEntity link = persist(txn, resolved, DetectionSource.MANUAL, null, true);
        learn(txn, link, remember);
        supersedeIfFullyAllocated(txn);
        return new LinkOutcome(txn.getId(), link.getId(), refresh(txn), false);
    }

    // ============================================================================================
    // Cash ledger helpers (6.12)
    // ============================================================================================

    /** Whether the line carries a locked link (cash entry edit / delete guard). */
    @Transactional(readOnly = true)
    public boolean hasLockedLinks(Long transactionId) {
        return linkDao.findByTransactionIdOrderByIdAsc(transactionId).stream().anyMatch(LinkEffects::isLocked);
    }

    /**
     * Removes every link of the line (cash entry delete / edit); rejects with {@link #LOCKED} when any is
     * locked. Payouts keep their status.
     */
    @Transactional
    public LinkOutcome removeAllLinks(Long transactionId) {
        BankTransactionEntity txn = findTxn(transactionId);
        List<BankTransactionLinkEntity> links = linkDao.findByTransactionIdOrderByIdAsc(txn.getId());
        for (BankTransactionLinkEntity link : links) {
            assertUnlocked(link);
        }
        boolean warn = false;
        for (BankTransactionLinkEntity link : links) {
            warn |= staysPaid(link);
            Map<String, Object> before = BankLedgerAudit.linkSnapshot(link);
            linkDao.delete(link);
            audit.write(BankTransactionLinkEntity.class, link.getId(), "DELETE", before, null);
        }
        entityManager.flush();
        links.forEach(effects::onRemoved);
        return new LinkOutcome(txn.getId(), null, refresh(txn), warn);
    }

    /** Recomputes and stores the {@code link_status} cache of a line (e.g. after a cash entry edit). */
    @Transactional
    public LinkStatus refreshStatus(Long transactionId) {
        return refresh(findTxn(transactionId));
    }

    // ============================================================================================
    // Internals
    // ============================================================================================

    /** A validated link: kind, scaled amount and the resolved targets of the kind. */
    private record Resolved(LinkKind kind, BigDecimal amount, WorkerPayoutEntity payout,
                            ProcurementDocumentEntity document, PaymentScheduleEntity schedule,
                            ProjectEntity project, UnplannedExpenseCategoryEntity category,
                            BankAccountEntity counterAccount, ClientProformaEntity proforma,
                            ExternalOrderEntity externalOrder, String note) {
        Resolved withAmount(BigDecimal value) {
            return new Resolved(kind, value, payout, document, schedule, project, category, counterAccount,
                    proforma, externalOrder, note);
        }

        Resolved withNote(String value) {
            return new Resolved(kind, amount, payout, document, schedule, project, category, counterAccount,
                    proforma, externalOrder, value);
        }
    }

    /** Kind, direction and the targets of the kind (R13.2, R13.3); the amount is left unset. */
    private Resolved resolveTargets(BankTransactionEntity txn, LinkRequest req) {
        return resolveTargets(txn, req, null);
    }

    /**
     * As {@link #resolveTargets(BankTransactionEntity, LinkRequest)}, but when {@code replaced} is the link
     * being overridden, an order it already pays (and which the ledger therefore marked {@code PAID}) stays
     * linkable: the replacement validates "as if the old link were gone" (FOR-11-03 R16.3).
     */
    private Resolved resolveTargets(BankTransactionEntity txn, LinkRequest req, BankTransactionLinkEntity replaced) {
        if (req != null && req.clientPaymentId() != null) {
            req = addressByClientPayment(req);
        }
        if (req == null || req.kind() == null) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, TARGET_REQUIRED);
        }
        LinkKind kind = req.kind();
        assertKindAllowed(txn, kind);

        WorkerPayoutEntity payout = null;
        ProcurementDocumentEntity document = null;
        PaymentScheduleEntity schedule = null;
        ProjectEntity project = null;
        UnplannedExpenseCategoryEntity category = null;
        BankAccountEntity counterAccount = null;
        ClientProformaEntity proforma = null;
        ExternalOrderEntity externalOrder = null;
        switch (kind) {
            case WORKER_PAYOUT -> payout = workerPayoutDao.findById(required(req.workerPayoutId()))
                    .orElseThrow(BankLinkService::notFound);
            case PROCUREMENT -> {
                document = procurementDocumentDao.findById(required(req.procurementDocumentId()))
                        .orElseThrow(BankLinkService::notFound);
                project = document.getProject();
            }
            case CLIENT_PAYMENT -> {
                schedule = paymentScheduleDao.findById(required(req.paymentScheduleId()))
                        .orElseThrow(BankLinkService::notFound);
                project = schedule.getProject();
            }
            case OTHER_EXPENSE -> {
                category = categoryDao.findById(required(req.unplannedCategoryId()))
                        .orElseThrow(BankLinkService::notFound);
                project = optionalProject(req.projectId());
            }
            case OTHER_INCOME -> project = optionalProject(req.projectId());
            case INTERNAL_TRANSFER -> {
                if (req.counterAccountId() != null) {
                    counterAccount = bankAccountDao.findById(req.counterAccountId())
                            .orElseThrow(BankLinkService::notFound);
                }
            }
            case PROFORMA_PAYMENT -> {
                assertPlnOrConvertible(txn);
                proforma = clientProformaDao.findById(required(req.clientProformaId()))
                        .orElseThrow(BankLinkService::notFound);
                if (proforma.getStatus() != ProformaStatus.ISSUED
                        && proforma.getStatus() != ProformaStatus.PARTIALLY_PAID) {
                    throw new ForemenApiException(HttpStatus.CONFLICT, PROFORMA_NOT_LINKABLE);
                }
                project = proforma.getProject();
            }
            case EXTERNAL_ORDER_PAYMENT -> {
                assertPlnOrConvertible(txn);
                externalOrder = externalOrderDao.findById(required(req.externalOrderId()))
                        .orElseThrow(BankLinkService::notFound);
                boolean linkable = externalOrder.getStatus() == ExternalOrderStatus.SENT_FOR_PAYMENT
                        || (externalOrder.getStatus() == ExternalOrderStatus.PAID
                        && (externalOrder.getPaidSource() == PaidSource.FINANCIER
                        || replacesLinkOf(replaced, externalOrder)));
                if (!linkable) {
                    throw new ForemenApiException(HttpStatus.CONFLICT, EXTERNAL_ORDER_NOT_LINKABLE);
                }
                project = externalOrder.getProject();
            }
        }
        return new Resolved(kind, null, payout, document, schedule, project, category, counterAccount,
                proforma, externalOrder, req.note());
    }

    /**
     * FOR-11-06 (R1.8) - maps a {@code clientPaymentId} onto the stored targets: a {@code WORKS} payment is a
     * {@code CLIENT_PAYMENT} on the schedule of its tranche, a {@code MATERIALS} payment a
     * {@code PROFORMA_PAYMENT} on its proforma. The request kind may be omitted; a different one, or an old
     * target field next to the payment id, is a 400 ({@link #TARGET_REQUIRED}).
     */
    private LinkRequest addressByClientPayment(LinkRequest req) {
        if (req.paymentScheduleId() != null || req.clientProformaId() != null) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, TARGET_REQUIRED);
        }
        ClientPaymentEntity payment = entityManager.find(ClientPaymentEntity.class, req.clientPaymentId());
        if (payment == null) {
            throw notFound();
        }
        if (payment.getKind() == ClientPaymentKind.WORKS) {
            if (payment.getTranche() == null || payment.getTranche().getSchedule() == null) {
                throw notFound();
            }
            if (req.kind() != null && req.kind() != LinkKind.CLIENT_PAYMENT) {
                throw new ForemenApiException(HttpStatus.BAD_REQUEST, TARGET_REQUIRED);
            }
            return req.withKind(LinkKind.CLIENT_PAYMENT)
                    .withPaymentSchedule(payment.getTranche().getSchedule().getId());
        }
        if (payment.getProforma() == null) {
            throw notFound();
        }
        if (req.kind() != null && req.kind() != LinkKind.PROFORMA_PAYMENT) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, TARGET_REQUIRED);
        }
        return req.withKind(LinkKind.PROFORMA_PAYMENT).withClientProforma(payment.getProforma().getId());
    }

    private static boolean replacesLinkOf(BankTransactionLinkEntity replaced, ExternalOrderEntity order) {
        return replaced != null && replaced.getExternalOrder() != null
                && replaced.getExternalOrder().getId().equals(order.getId());
    }

    /** Full link validation: targets, amount and the allocation bounds (Property 3). */
    private Resolved resolve(BankTransactionEntity txn, LinkRequest req) {
        return resolve(txn, req, null);
    }

    /**
     * Full link validation, as if {@code replaced} (a link of the same line being overridden) were
     * already gone: its amount is excluded from the line and target sums.
     */
    private Resolved resolve(BankTransactionEntity txn, LinkRequest req, BankTransactionLinkEntity replaced) {
        Resolved t = resolveTargets(txn, req, replaced);
        BigDecimal lineRemainder = lineRemainder(txn, replaced);
        // FOR-11-07b bug-report R1 #7: a proforma / order is settled in PLN; a foreign line is converted with the
        // NBP rate of the last business day before the booking date and the link amount is stored in PLN.
        Fx fx = isPlnSettled(t.kind()) ? fxOf(txn) : null;
        if (fx != null) {
            lineRemainder = scale(lineRemainder.multiply(fx.rate()));
            t = t.withNote(fxNote(t.note(), txn, fx));
        }
        WorkerPayoutEntity payout = t.payout();
        ProcurementDocumentEntity document = t.document();
        BigDecimal payoutLinked = payoutLinked(payout, replaced);
        BigDecimal documentLinked = documentLinked(document, replaced);
        BigDecimal targetRemaining = proformaOrOrderRemaining(t, replaced);
        BigDecimal amount = req.amount() != null
                ? scale(req.amount())
                : defaultAmount(lineRemainder, payout, payoutLinked, document, documentLinked, targetRemaining);
        if (req.amount() == null && amount.signum() <= 0) {
            // The default is exhausted: either the line or the target has nothing left to link.
            throw lineRemainder.signum() <= 0
                    ? new ForemenApiException(HttpStatus.BAD_REQUEST, OVER_ALLOCATED)
                    : new ForemenApiException(HttpStatus.CONFLICT, TARGET_OVER_LINKED);
        }
        assertAmount(amount);
        if (amount.compareTo(lineRemainder) > 0) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, OVER_ALLOCATED);
        }
        if (payout != null) {
            if (payout.getStatus() == PayoutStatus.PLANNED && amount.compareTo(payout.getAmount()) != 0) {
                throw new ForemenApiException(HttpStatus.CONFLICT, PAYOUT_AMOUNT_MISMATCH);
            }
            if (payoutLinked.add(amount).compareTo(payout.getAmount()) > 0) {
                throw new ForemenApiException(HttpStatus.CONFLICT, TARGET_OVER_LINKED);
            }
        }
        if (document != null && document.getDocumentTotal() != null
                && documentLinked.add(amount).compareTo(document.getDocumentTotal()) > 0) {
            throw new ForemenApiException(HttpStatus.CONFLICT, TARGET_OVER_LINKED);
        }
        if (targetRemaining != null && amount.compareTo(targetRemaining) > 0) {
            throw new ForemenApiException(HttpStatus.CONFLICT, TARGET_OVER_LINKED);
        }
        return t.withAmount(amount);
    }

    /** Σ links to the payout, minus the link being replaced when it points to the same payout. */
    private BigDecimal payoutLinked(WorkerPayoutEntity payout, BankTransactionLinkEntity replaced) {
        if (payout == null) {
            return BigDecimal.ZERO;
        }
        BigDecimal linked = nz(linkDao.sumAmountByWorkerPayoutId(payout.getId()));
        boolean same = replaced != null && replaced.getWorkerPayout() != null
                && replaced.getWorkerPayout().getId().equals(payout.getId());
        return same ? linked.subtract(replaced.getAmount()) : linked;
    }

    /** Σ links to the document, minus the link being replaced when it points to the same document. */
    private BigDecimal documentLinked(ProcurementDocumentEntity document, BankTransactionLinkEntity replaced) {
        if (document == null) {
            return BigDecimal.ZERO;
        }
        BigDecimal linked = nz(linkDao.sumAmountByProcurementDocumentId(document.getId()));
        boolean same = replaced != null && replaced.getProcurementDocument() != null
                && replaced.getProcurementDocument().getId().equals(document.getId());
        return same ? linked.subtract(replaced.getAmount()) : linked;
    }

    /**
     * What is still linkable on a proforma ({@code totalGross − Σ PROFORMA_PAYMENT links}) or an external
     * order ({@code payableGross − Σ EXTERNAL_ORDER_PAYMENT links}); {@code null} for every other kind.
     * The link being replaced is excluded when it points at the same target.
     */
    private BigDecimal proformaOrOrderRemaining(Resolved t, BankTransactionLinkEntity replaced) {
        if (t.proforma() != null) {
            BigDecimal linked = nz(linkDao.sumAmountByClientProformaId(t.proforma().getId()));
            boolean same = replaced != null && replaced.getClientProforma() != null
                    && replaced.getClientProforma().getId().equals(t.proforma().getId());
            return scale(nz(t.proforma().getTotalGross()).subtract(same ? linked.subtract(replaced.getAmount()) : linked));
        }
        if (t.externalOrder() != null) {
            BigDecimal linked = nz(linkDao.sumAmountByExternalOrderId(t.externalOrder().getId()));
            boolean same = replaced != null && replaced.getExternalOrder() != null
                    && replaced.getExternalOrder().getId().equals(t.externalOrder().getId());
            return scale(payableGross(t.externalOrder()).subtract(same ? linked.subtract(replaced.getAmount()) : linked));
        }
        return null;
    }

    /** {@code payableGross} of the order: lines at purchase price plus the delivery cost (R11.5). */
    private BigDecimal payableGross(ExternalOrderEntity order) {
        List<ExternalOrderMath.LineInput> inputs = new ArrayList<>();
        for (ExternalOrderLineEntity line : externalOrderLineDao.findByExternalOrderId(order.getId())) {
            inputs.add(new ExternalOrderMath.LineInput(line.getUnitPurchaseNet(), line.getQuantity(),
                    line.getPurchaseVatRate() == null ? null : line.getPurchaseVatRate().getRate()));
        }
        BigDecimal deliveryVat = order.getDeliveryVatRate() == null ? null : order.getDeliveryVatRate().getRate();
        return ExternalOrderMath.compute(inputs, order.getDeliveryCostNet(), deliveryVat).payableGross();
    }

    /** Line remainder, capped by the target remainder; a PLANNED payout defaults to its own amount. */
    private static BigDecimal defaultAmount(BigDecimal lineRemainder, WorkerPayoutEntity payout,
                                            BigDecimal payoutLinked, ProcurementDocumentEntity document,
                                            BigDecimal documentLinked, BigDecimal targetRemaining) {
        if (targetRemaining != null) {
            return scale(lineRemainder.min(targetRemaining));
        }
        if (payout != null) {
            if (payout.getStatus() == PayoutStatus.PLANNED) {
                return scale(payout.getAmount());
            }
            return scale(lineRemainder.min(payout.getAmount().subtract(payoutLinked)));
        }
        if (document != null && document.getDocumentTotal() != null) {
            return scale(lineRemainder.min(document.getDocumentTotal().subtract(documentLinked)));
        }
        return lineRemainder;
    }

    private BankTransactionLinkEntity persist(BankTransactionEntity txn, Resolved r, DetectionSource source,
                                              BigDecimal confidence, boolean confirmed) {
        BankTransactionLinkEntity link = persistWithoutAudit(txn, r, source, confidence, confirmed);
        audit.write(BankTransactionLinkEntity.class, link.getId(), "CREATE", null, BankLedgerAudit.linkSnapshot(link));
        return link;
    }

    /** Saves the link (so it has an id for the external ref), then runs its effects. */
    private BankTransactionLinkEntity persistWithoutAudit(BankTransactionEntity txn, Resolved r,
                                                          DetectionSource source, BigDecimal confidence,
                                                          boolean confirmed) {
        BankTransactionLinkEntity link = new BankTransactionLinkEntity();
        link.setTransaction(txn);
        link.setKind(r.kind());
        link.setAmount(r.amount());
        link.setWorkerPayout(r.payout());
        link.setProcurementDocument(r.document());
        link.setPaymentSchedule(r.schedule());
        link.setProject(r.project());
        link.setUnplannedCategory(r.category());
        link.setCounterAccount(r.counterAccount());
        link.setClientProforma(r.proforma());
        link.setExternalOrder(r.externalOrder());
        link.setSource(source);
        link.setConfidence(source == DetectionSource.MANUAL ? null : confidence);
        link.setNote(r.note());
        if (confirmed) {
            link.setConfirmedAt(OffsetDateTime.now());
            link.setConfirmedBy(BankLedgerAudit.currentUser());
        }
        BankTransactionLinkEntity saved = linkDao.save(link);
        entityManager.flush();
        effects.apply(txn, saved);
        if (saved.getPaymentTransaction() != null) {
            saved = linkDao.save(saved);
        }
        return saved;
    }

    private List<BankTransactionSuggestionEntity> storeSuggestions(BankTransactionEntity txn,
                                                                   List<SuggestionDraft> drafts, int firstRank) {
        List<BankTransactionSuggestionEntity> saved = new ArrayList<>();
        if (drafts == null || txn.getIgnoredReason() != null) {
            return saved;
        }
        int rank = firstRank;
        for (SuggestionDraft draft : drafts) {
            Resolved r;
            try {
                r = resolveSuggestionTarget(txn, draft.target());
            } catch (ForemenApiException e) {
                log.info("Suggestion skipped for bank transaction {}: {}", txn.getId(), e.getMessage());
                continue;
            }
            BankTransactionSuggestionEntity s = new BankTransactionSuggestionEntity();
            s.setTransaction(txn);
            s.setKind(r.kind());
            s.setAmount(r.amount());
            s.setWorkerPayout(r.payout());
            s.setProcurementDocument(r.document());
            s.setPaymentSchedule(r.schedule());
            s.setProject(r.project());
            s.setUnplannedCategory(r.category());
            s.setCounterAccount(r.counterAccount());
            s.setClientProforma(r.proforma());
            s.setExternalOrder(r.externalOrder());
            s.setRank((short) rank++);
            s.setRationale(truncate(draft.rationale()));
            s.setStatus(SuggestionStatus.OPEN);
            s.setSource(draft.source());
            s.setConfidence(confidence(draft.confidence()));
            s.setNote(r.note());
            saved.add(suggestionDao.save(s));
        }
        return saved;
    }

    /**
     * Suggestion targets: direction + required targets as for links; the amount defaults like a link.
     * The allocation bounds are not enforced here ({@link #confirmSuggestion} re-validates). A
     * non-positive amount (e.g. the line is already fully allocated) skips the suggestion.
     */
    private Resolved resolveSuggestionTarget(BankTransactionEntity txn, LinkRequest req) {
        Resolved t = resolveTargets(txn, req);
        BigDecimal amount = req.amount() != null
                ? scale(req.amount())
                : defaultAmount(lineRemainder(txn), t.payout(), payoutLinked(t.payout(), null),
                        t.document(), documentLinked(t.document(), null), proformaOrOrderRemaining(t, null));
        assertAmount(amount);
        return t.withAmount(amount);
    }

    private static LinkRequest toRequest(BankTransactionSuggestionEntity s) {
        return new LinkRequest(s.getKind(), s.getAmount(),
                s.getWorkerPayout() == null ? null : s.getWorkerPayout().getId(),
                s.getProcurementDocument() == null ? null : s.getProcurementDocument().getId(),
                s.getPaymentSchedule() == null ? null : s.getPaymentSchedule().getId(),
                s.getProject() == null ? null : s.getProject().getId(),
                s.getUnplannedCategory() == null ? null : s.getUnplannedCategory().getId(),
                s.getCounterAccount() == null ? null : s.getCounterAccount().getId(),
                s.getClientProforma() == null ? null : s.getClientProforma().getId(),
                s.getExternalOrder() == null ? null : s.getExternalOrder().getId(),
                s.getNote());
    }

    private void supersedeOpen(Long transactionId, Long exceptId) {
        for (BankTransactionSuggestionEntity s
                : suggestionDao.findByTransactionIdAndStatusOrderByRankAsc(transactionId, SuggestionStatus.OPEN)) {
            if (exceptId != null && exceptId.equals(s.getId())) {
                continue;
            }
            s.setStatus(SuggestionStatus.SUPERSEDED);
            suggestionDao.save(s);
        }
    }

    /** Open suggestions are moot once the line is fully allocated. */
    private void supersedeIfFullyAllocated(BankTransactionEntity txn) {
        if (lineRemainder(txn).signum() == 0) {
            supersedeOpen(txn.getId(), null);
        }
    }

    private void learn(BankTransactionEntity txn, BankTransactionLinkEntity link, boolean remember) {
        if (remember && txn.getOrigin() == LedgerOrigin.BANK_FEED) {
            ruleService.learn(txn, link);
        }
    }

    /** Recomputes the {@code link_status} cache (R13.5) from the persisted links and open suggestions. */
    private LinkStatus refresh(BankTransactionEntity txn) {
        List<BankTransactionLinkEntity> links = linkDao.findByTransactionIdOrderByIdAsc(txn.getId());
        List<BigDecimal> amounts = lineCurrencyAmounts(txn, links);
        List<LinkStatusDeriver.LinkFact> facts = new java.util.ArrayList<>();
        for (int i = 0; i < links.size(); i++) {
            BankTransactionLinkEntity l = links.get(i);
            facts.add(new LinkStatusDeriver.LinkFact(amounts.get(i), l.getSource(), l.getConfirmedAt() != null));
        }
        int open = (int) suggestionDao.countByTransactionIdAndStatus(txn.getId(), SuggestionStatus.OPEN);
        LinkStatus status = LinkStatusDeriver.derive(txn.getIgnoredReason() != null, txn.getAmount(), facts, open);
        txn.setLinkStatus(status);
        transactionDao.save(txn);
        return status;
    }

    private BigDecimal lineRemainder(BankTransactionEntity txn) {
        return lineRemainder(txn, null);
    }

    private BigDecimal lineRemainder(BankTransactionEntity txn, BankTransactionLinkEntity excluded) {
        List<BankTransactionLinkEntity> links = linkDao.findByTransactionIdOrderByIdAsc(txn.getId()).stream()
                .filter(l -> excluded == null || !excluded.getId().equals(l.getId())).toList();
        return scale(txn.getAmount().abs().subtract(sum(lineCurrencyAmounts(txn, links))));
    }

    /**
     * Link amounts in the line currency (R1 #7): PLN-settled links of a foreign line hold PLN and are restated
     * with the line's NBP rate; a cent of conversion rounding is absorbed so the sum never exceeds the line.
     */
    private List<BigDecimal> lineCurrencyAmounts(BankTransactionEntity txn, List<BankTransactionLinkEntity> links) {
        boolean restate = !isPln(txn) && links.stream().anyMatch(l -> isPlnSettled(l.getKind()));
        if (!restate) {
            return links.stream().map(BankTransactionLinkEntity::getAmount).toList();
        }
        Fx fx = fxOf(txn);
        List<BigDecimal> out = new java.util.ArrayList<>();
        for (BankTransactionLinkEntity l : links) {
            out.add(isPlnSettled(l.getKind())
                    ? l.getAmount().divide(fx.rate(), 2, java.math.RoundingMode.HALF_UP) : l.getAmount());
        }
        BigDecimal over = sum(out).subtract(txn.getAmount().abs());
        BigDecimal remainderGap = over.negate();
        boolean lastConverted = isPlnSettled(links.get(links.size() - 1).getKind());
        if (lastConverted && over.signum() > 0 && over.compareTo(new BigDecimal("0.01")) <= 0) {
            out.set(out.size() - 1, out.get(out.size() - 1).subtract(over));
        } else if (lastConverted && remainderGap.signum() > 0 && remainderGap.compareTo(new BigDecimal("0.01")) <= 0) {
            out.set(out.size() - 1, out.get(out.size() - 1).add(remainderGap));
        }
        return out;
    }

    /** PLN per unit of the line currency (R1 #7), with the NBP table it comes from. */
    private record Fx(BigDecimal rate, java.time.LocalDate tableDate) {
    }

    private static boolean isPlnSettled(LinkKind kind) {
        return kind == LinkKind.PROFORMA_PAYMENT || kind == LinkKind.EXTERNAL_ORDER_PAYMENT;
    }

    private static boolean isPln(BankTransactionEntity txn) {
        String currency = txn.getCurrency() == null ? null : txn.getCurrency().strip();
        return currency == null || "PLN".equalsIgnoreCase(currency);
    }

    /** {@code null} for a PLN line; otherwise the NBP rate of the last business day before the booking date. */
    private Fx fxOf(BankTransactionEntity txn) {
        if (isPln(txn)) {
            return null;
        }
        if (fxService == null || txn.getBookingDate() == null) {
            throw new ForemenApiException(HttpStatus.CONFLICT, CURRENCY_MISMATCH);
        }
        com.foremen.service.bank.fx.NbpExchangeRateService.FxTable table =
                fxService.rates(txn.getBookingDate().minusDays(1));
        BigDecimal rate = table.plnPerUnit().get(txn.getCurrency().strip().toUpperCase(java.util.Locale.ROOT));
        if (rate == null || rate.signum() <= 0) {
            throw new ForemenApiException(HttpStatus.CONFLICT, CURRENCY_MISMATCH);
        }
        return new Fx(rate, table.effectiveDate());
    }

    private static String fxNote(String note, BankTransactionEntity txn, Fx fx) {
        String line = "NBP " + txn.getCurrency().strip().toUpperCase(java.util.Locale.ROOT) + "/PLN "
                + fx.rate().stripTrailingZeros().toPlainString() + " (" + fx.tableDate() + ")";
        String merged = note == null || note.isBlank() ? line : note.strip() + " · " + line;
        return merged.length() > 500 ? merged.substring(0, 500) : merged;
    }

    private void assertLinkable(BankTransactionEntity txn) {
        if (txn.getIgnoredReason() != null) {
            throw new ForemenApiException(HttpStatus.CONFLICT, TRANSACTION_IGNORED);
        }
        if (txn.getStatus() == BankTxnStatus.PENDING) {
            throw new ForemenApiException(HttpStatus.CONFLICT, NOT_POSTED);
        }
    }

    /** R1 #7: a foreign line is accepted when it can be converted; without the FX service it stays PLN only. */
    private void assertPlnOrConvertible(BankTransactionEntity txn) {
        if (!isPln(txn) && fxService == null) {
            assertPln(txn);
        }
    }

    /** FOR-11-03 (R7.4): proformas and external orders are settled in PLN only. */
    private static void assertPln(BankTransactionEntity txn) {
        String currency = txn.getCurrency() == null ? null : txn.getCurrency().strip();
        if (!"PLN".equalsIgnoreCase(currency)) {
            throw new ForemenApiException(HttpStatus.CONFLICT, CURRENCY_MISMATCH);
        }
    }

    private static void assertKindAllowed(BankTransactionEntity txn, LinkKind kind) {
        // FOR-11-03 (R7.1): a proforma is paid by a credit line, an external order by a debit line.
        if (kind == LinkKind.PROFORMA_PAYMENT || kind == LinkKind.EXTERNAL_ORDER_PAYMENT) {
            boolean credit = txn.getAmount().signum() > 0;
            if (credit != (kind == LinkKind.PROFORMA_PAYMENT)) {
                throw new ForemenApiException(HttpStatus.BAD_REQUEST, KIND_DIRECTION);
            }
            return;
        }
        String direction = txn.getAmount().signum() < 0 ? ClassificationInput.EXPENSE : ClassificationInput.INCOME;
        if (!ClassifierAnswerValidator.allowedKinds(direction).contains(kind.name())) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, KIND_DIRECTION);
        }
    }

    private static void assertUnlocked(BankTransactionLinkEntity link) {
        if (LinkEffects.isLocked(link)) {
            throw new ForemenApiException(HttpStatus.CONFLICT, LOCKED);
        }
    }

    private static void assertAmount(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, AMOUNT_INVALID);
        }
    }

    private static boolean staysPaid(BankTransactionLinkEntity link) {
        return link.getKind() == LinkKind.WORKER_PAYOUT && link.getWorkerPayout() != null
                && link.getWorkerPayout().getStatus() == PayoutStatus.PAID;
    }

    private ProjectEntity optionalProject(Long projectId) {
        return projectId == null ? null : projectDao.findById(projectId).orElseThrow(BankLinkService::notFound);
    }

    private BankTransactionEntity findTxn(Long id) {
        return transactionDao.findById(id).orElseThrow(BankLinkService::notFound);
    }

    private static Long required(Long id) {
        if (id == null) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, TARGET_REQUIRED);
        }
        return id;
    }

    static ForemenApiException notFound() {
        return new ForemenApiException(HttpStatus.NOT_FOUND, NOT_FOUND);
    }

    private static Map<String, Object> ignoreSnapshot(BankTransactionEntity txn) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ignored", txn.getIgnoredReason() != null);
        m.put("ignoredReason", txn.getIgnoredReason());
        return m;
    }

    private static BigDecimal confidence(BigDecimal value) {
        if (value == null) {
            return null;
        }
        BigDecimal clamped = value.max(BigDecimal.ZERO).min(BigDecimal.ONE);
        return clamped.setScale(3, RoundingMode.HALF_UP);
    }

    private static String truncate(String s) {
        return s == null || s.length() <= RATIONALE_MAX ? s : s.substring(0, RATIONALE_MAX);
    }

    private static BigDecimal sum(Collection<BigDecimal> values) {
        BigDecimal total = BigDecimal.ZERO;
        for (BigDecimal v : values) {
            total = total.add(nz(v));
        }
        return total;
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    static BigDecimal scale(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }
}
