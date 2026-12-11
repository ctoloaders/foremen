package com.foremen.service.bank.expected;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.dao.BankAccountDao;
import com.foremen.dao.BankTransactionDao;
import com.foremen.dao.ClientProformaCashPaymentDao;
import com.foremen.dao.model.BankAccountEntity;
import com.foremen.dao.model.BankAccountType;
import com.foremen.dao.model.BankTransactionEntity;
import com.foremen.dao.model.BankTxnStatus;
import com.foremen.dao.model.LedgerChannel;
import com.foremen.dao.model.LedgerOrigin;
import com.foremen.dao.model.LinkStatus;
import com.foremen.dao.model.SystemSource;
import com.foremen.dao.model.UserEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.bank.link.BankLedgerAudit;
import com.foremen.service.bank.link.BankLinkService;
import com.foremen.service.bank.link.LinkRequest;

import jakarta.persistence.EntityManager;

/**
 * FOR-11-07 bug-report Round 2 #5: an income the user confirmed before the bank line arrived (a client sent the
 * proof of payment today, the bank shows the line on the next banking day).
 *
 * <p>{@link #record} writes an {@link BankTxnStatus#EXPECTED} line on a BANK account (origin SYSTEM, source
 * {@link SystemSource#PROFORMA_BANK_EXPECTED}, source id = the payment row id) and links it to the proforma, so the
 * proforma counts as paid at once. {@link #adopt} is called by the bank import before it inserts a new POSTED line: an
 * EXPECTED line of the same account with the same amount and a close date turns into the real bank line (same row,
 * same links), so no duplicate appears. {@link #delete} removes a line that was not adopted (the payment is voided).
 */
@Service
public class ExpectedBankEntryService {

    /** 400 — no BANK account could be chosen for the expected line. */
    public static final String ACCOUNT_REQUIRED = "error.bank.expected.accountRequired";
    /** 400 — the account is not a usable BANK account. */
    public static final String NOT_BANK_ACCOUNT = "error.bank.expected.notBankAccount";
    /** 409 — the payment already has its expected line. */
    public static final String ALREADY_RECORDED = "error.bank.expected.alreadyRecorded";

    /** The bank line may be booked this many days before the date the user entered (weekend, time zone). */
    static final int DAYS_BEFORE = 7;
    /** ... and this many days after it (payment confirmation to booking). */
    static final int DAYS_AFTER = 30;

    private final BankAccountDao accountDao;
    private final BankTransactionDao transactionDao;
    private final ClientProformaCashPaymentDao paymentDao;
    private final BankLinkService linkService;
    private final BankLedgerAudit audit;
    private final EntityManager entityManager;

    public ExpectedBankEntryService(BankAccountDao accountDao, BankTransactionDao transactionDao,
                                    ClientProformaCashPaymentDao paymentDao, BankLinkService linkService,
                                    BankLedgerAudit audit, EntityManager entityManager) {
        this.accountDao = accountDao;
        this.transactionDao = transactionDao;
        this.paymentDao = paymentDao;
        this.linkService = linkService;
        this.audit = audit;
        this.entityManager = entityManager;
    }

    /**
     * @param sourceId      the payment row id
     * @param accountId     the BANK account; {@code null} → the account whose IBAN is {@code payeeAccount}
     * @param payeeAccount  the payee account number of the document (used when {@code accountId} is {@code null})
     * @param amount        the positive amount
     * @param date          the date the payment was confirmed
     * @param counterparty  payer name; nullable
     * @param title         e.g. the proforma number
     * @param link          the link to create on the line
     * @param payerUserId   the payer user; nullable
     */
    public record Entry(Long sourceId, Long accountId, String payeeAccount, BigDecimal amount, LocalDate date,
                        String counterparty, String title, LinkRequest link, Long payerUserId) {
    }

    @Transactional
    public Long record(Entry entry) {
        if (transactionDao.findBySystemSourceAndSystemSourceId(SystemSource.PROFORMA_BANK_EXPECTED,
                entry.sourceId()).isPresent()) {
            throw new ForemenApiException(HttpStatus.CONFLICT, ALREADY_RECORDED);
        }
        BankAccountEntity account = resolveAccount(entry.accountId(), entry.payeeAccount());
        BankTransactionEntity txn = new BankTransactionEntity();
        txn.setAccount(account);
        txn.setChannel(LedgerChannel.BANK);
        txn.setOrigin(LedgerOrigin.SYSTEM);
        txn.setStatus(BankTxnStatus.EXPECTED);
        txn.setAmount(scale(entry.amount()));
        txn.setCurrency(account.getCurrency());
        txn.setOperationDate(entry.date());
        txn.setBookingDate(entry.date());
        txn.setCounterpartyName(truncate(entry.counterparty(), 255));
        txn.setTitle(entry.title());
        txn.setLinkStatus(LinkStatus.UNLINKED);
        txn.setSystemSource(SystemSource.PROFORMA_BANK_EXPECTED);
        txn.setSystemSourceId(entry.sourceId());
        txn.setCreatedByUser(BankLedgerAudit.currentUser());
        if (entry.payerUserId() != null) {
            txn.setPayerUser(entityManager.getReference(UserEntity.class, entry.payerUserId()));
        }
        txn = transactionDao.save(txn);
        entityManager.flush();
        audit.write(BankTransactionEntity.class, txn.getId(), "CREATE", null, snapshot(txn));
        if (entry.link() != null) {
            linkService.createLink(txn.getId(), entry.link(), false);
        }
        return txn.getId();
    }

    /** Removes the expected line of a payment (with its links); nothing when it was adopted or never written. */
    @Transactional
    public void delete(Long sourceId) {
        BankTransactionEntity txn = transactionDao
                .findBySystemSourceAndSystemSourceId(SystemSource.PROFORMA_BANK_EXPECTED, sourceId).orElse(null);
        if (txn == null) {
            return;
        }
        Map<String, Object> before = snapshot(txn);
        linkService.removeAllLinks(txn.getId());
        transactionDao.delete(txn);
        entityManager.flush();
        audit.write(BankTransactionEntity.class, txn.getId(), "DELETE", before, null);
    }

    /**
     * The oldest EXPECTED line of {@code account} that this incoming bank row confirms: same amount, an income, and the
     * operation date within {@value #DAYS_BEFORE} days before to {@value #DAYS_AFTER} days after the confirmed date.
     * The line becomes a BANK_FEED line with the given external id; the caller then writes the provider fields. The payment row that owned it is
     * deleted (its link on the line keeps the proforma paid).
     */
    @Transactional
    public Optional<BankTransactionEntity> adopt(BankAccountEntity account, String externalId, BigDecimal amount,
                                                 LocalDate operationDate) {
        if (account == null || externalId == null || externalId.isBlank() || amount == null || operationDate == null || amount.signum() <= 0) {
            return Optional.empty();
        }
        BigDecimal wanted = scale(amount);
        List<BankTransactionEntity> candidates = transactionDao.findByAccountIdAndStatus(account.getId(),
                BankTxnStatus.EXPECTED);
        BankTransactionEntity match = candidates.stream()
                .filter(t -> t.getAmount() != null && t.getAmount().compareTo(wanted) == 0)
                .filter(t -> t.getOperationDate() != null
                        && !operationDate.isBefore(t.getOperationDate().minusDays(DAYS_BEFORE))
                        && !operationDate.isAfter(t.getOperationDate().plusDays(DAYS_AFTER)))
                .min(java.util.Comparator.comparing(BankTransactionEntity::getId))
                .orElse(null);
        if (match == null) {
            return Optional.empty();
        }
        Long paymentId = match.getSystemSourceId();
        // One step: the BANK_FEED origin needs the external id and drops the system source (DB checks).
        match.setExternalId(externalId);
        match.setOrigin(LedgerOrigin.BANK_FEED);
        match.setSystemSource(null);
        match.setSystemSourceId(null);
        if (paymentId != null) {
            paymentDao.findById(paymentId).ifPresent(paymentDao::delete);
        }
        return Optional.of(match);
    }

    private BankAccountEntity resolveAccount(Long accountId, String payeeAccount) {
        if (accountId != null) {
            BankAccountEntity account = accountDao.findById(accountId)
                    .orElseThrow(() -> new ForemenApiException(HttpStatus.NOT_FOUND, "error.entity.not.found",
                            accountId));
            if (account.getType() != BankAccountType.BANK || account.isArchived()) {
                throw new ForemenApiException(HttpStatus.BAD_REQUEST, NOT_BANK_ACCOUNT);
            }
            return account;
        }
        String number = normalize(payeeAccount);
        if (number != null) {
            for (BankAccountEntity a : accountDao.findBankAccountsWithNumber()) {
                if (a.isArchived()) {
                    continue;
                }
                if (number.equals(normalize(a.getIban())) || number.equals(normalize(a.getAccountNumber()))) {
                    return a;
                }
            }
        }
        throw new ForemenApiException(HttpStatus.BAD_REQUEST, ACCOUNT_REQUIRED);
    }

    private static String normalize(String s) {
        if (s == null) {
            return null;
        }
        String n = s.replaceAll("[\\s-]", "").toUpperCase(java.util.Locale.ROOT);
        if (n.startsWith("PL")) {
            n = n.substring(2);
        }
        return n.isEmpty() ? null : n;
    }

    private static BigDecimal scale(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    private static String truncate(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }

    private static Map<String, Object> snapshot(BankTransactionEntity t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.getId());
        m.put("accountId", t.getAccount() == null ? null : t.getAccount().getId());
        m.put("status", t.getStatus());
        m.put("amount", t.getAmount());
        m.put("operationDate", t.getOperationDate());
        m.put("systemSource", t.getSystemSource());
        m.put("systemSourceId", t.getSystemSourceId());
        return m;
    }
}
