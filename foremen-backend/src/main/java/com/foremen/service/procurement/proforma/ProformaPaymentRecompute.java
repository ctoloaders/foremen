package com.foremen.service.procurement.proforma;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.dao.BankTransactionLinkDao;
import com.foremen.dao.ClientProformaCashPaymentDao;
import com.foremen.dao.ClientProformaDao;
import com.foremen.dao.model.ClientProformaEntity;
import com.foremen.exception.ForemenApiException;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

/**
 * FOR-11-03 (R8) and FOR-11-07 (R4.4, R4.5, R13.2): the single place where a proforma follows the money.
 * Locks the proforma row, recomputes {@code paidGross = Σ PROFORMA_PAYMENT links + Σ non-void cash
 * payments}, derives the status with {@link ProformaStatusDeriver} and, when it becomes {@code PAID} for the
 * first time, runs the release (which publishes {@link ProformaPaidEvent} once).
 *
 * <p>Called by the bank-link path ({@link ProformaPaymentService}) and by the cash-payment service, always in
 * the caller's transaction. A released proforma is never touched again (positions are never un-released); a
 * draft or cancelled proforma is ignored.
 */
@Service
public class ProformaPaymentRecompute {

    private final ClientProformaDao dao;
    private final BankTransactionLinkDao linkDao;
    private final ClientProformaCashPaymentDao cashDao;
    private final ProformaReleaseService releaseService;
    private final ClientProformaService proformaService;
    private final EntityManager entityManager;

    public ProformaPaymentRecompute(ClientProformaDao dao,
                                    BankTransactionLinkDao linkDao,
                                    ClientProformaCashPaymentDao cashDao,
                                    ProformaReleaseService releaseService,
                                    ClientProformaService proformaService,
                                    EntityManager entityManager) {
        this.dao = dao;
        this.linkDao = linkDao;
        this.cashDao = cashDao;
        this.releaseService = releaseService;
        this.proformaService = proformaService;
        this.entityManager = entityManager;
    }

    @Transactional(propagation = Propagation.REQUIRED)
    public void recompute(Long proformaId) {
        ClientProformaEntity proforma = entityManager.find(ClientProformaEntity.class, proformaId,
                LockModeType.PESSIMISTIC_WRITE);
        if (proforma == null) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, ClientProformaService.ENTITY_NOT_FOUND, proformaId);
        }
        ProformaStatus current = proforma.getStatus();
        if (current == ProformaStatus.DRAFT || current == ProformaStatus.CANCELLED
                || proforma.getReleasedAt() != null) {
            return;
        }
        // The just-saved / just-deleted link or cash row must be visible to the aggregate queries.
        entityManager.flush();
        BigDecimal paid = paidOf(proformaId);
        ProformaStatus target = ProformaStatusDeriver.derive(proforma.getTotalGross(), paid, current);
        boolean paidChanged = proforma.getPaidGross() == null || proforma.getPaidGross().compareTo(paid) != 0;
        if (!paidChanged && target == current) {
            return;
        }
        String before = proformaService.serializeEntity(proforma);
        proforma.setPaidGross(paid);
        if (target != current) {
            if (!ProformaStatusMachine.canMove(current, target, paid, false)) {
                throw new ForemenApiException(HttpStatus.CONFLICT, ProformaIssueService.STATUS_NOT_ALLOWED);
            }
            proforma.setStatus(target);
        }
        if (target == ProformaStatus.PAID) {
            if (proforma.getPaidAt() == null) {
                proforma.setPaidAt(OffsetDateTime.now());
            }
        } else {
            proforma.setPaidAt(null);
        }
        dao.save(proforma);
        if (target == ProformaStatus.PAID) {
            releaseService.release(proforma);
        }
        entityManager.flush();
        proformaService.saveAuditWithSnapshot(before, proforma, "UPDATE");
    }

    /** {@code Σ links + Σ non-void cash}; never null. */
    public BigDecimal paidOf(Long proformaId) {
        BigDecimal links = linkDao.sumAmountByClientProformaId(proformaId);
        BigDecimal cash = cashDao.sumActiveByProformaId(proformaId);
        return (links == null ? BigDecimal.ZERO : links).add(cash == null ? BigDecimal.ZERO : cash);
    }
}
