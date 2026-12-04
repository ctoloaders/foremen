package com.foremen.service.procurement.proforma;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.service.bank.link.ProformaLedgerEffects;

/**
 * FOR-11-03 (R8): makes the proforma follow the money. Called by {@code LinkEffects} after a
 * {@code PROFORMA_PAYMENT} link was created, replaced or removed, in the same transaction. The recompute
 * itself (links plus FOR-11-07 cash payments, status, release) lives in {@link ProformaPaymentRecompute}.
 */
@Service
public class ProformaPaymentService implements ProformaLedgerEffects {

    private final ProformaPaymentRecompute recompute;

    public ProformaPaymentService(ProformaPaymentRecompute recompute) {
        this.recompute = recompute;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void onLinkChanged(Long proformaId) {
        recompute.recompute(proformaId);
    }
}
