package com.foremen.service.procurement.proforma;

import java.util.Comparator;
import java.util.List;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.controller.model.ClientPaymentDto;
import com.foremen.dao.ClientProformaDao;
import com.foremen.dao.ClientProformaPurchaseDao;
import com.foremen.dao.ClientProformaPurchaseDayDao;
import com.foremen.dao.model.ClientProformaEntity;
import com.foremen.dao.model.ClientProformaPurchaseEntity;
import com.foremen.dao.model.ProcurementLineEntity;

/**
 * FOR-06-14 (R2.10): reads the stored state of a Materials_Draft (mode, VAT, Markup, sources, edited prices)
 * for the staff proforma block of the payment read model.
 */
@Component
public class ProformaPurchaseDraftReader {

    private final ClientProformaDao proformaDao;
    private final ClientProformaPurchaseDao purchaseDao;
    private final ClientProformaPurchaseDayDao dayDao;

    public ProformaPurchaseDraftReader(ClientProformaDao proformaDao, ClientProformaPurchaseDao purchaseDao,
                                       ClientProformaPurchaseDayDao dayDao) {
        this.proformaDao = proformaDao;
        this.purchaseDao = purchaseDao;
        this.dayDao = dayDao;
    }

    /** Returns the block with {@code purchaseDraft} filled for a {@code CONSTRUCTION_MATERIALS} proforma. */
    @Transactional(readOnly = true)
    public ClientPaymentDto.ProformaBlock attach(ClientPaymentDto.ProformaBlock block) {
        if (block == null || block.type() != ProformaType.CONSTRUCTION_MATERIALS) {
            return block;
        }
        ClientProformaEntity pf = proformaDao.findById(block.proformaId()).orElse(null);
        if (pf == null) {
            return block;
        }
        List<ClientPaymentDto.PurchaseDraftSource> sources = purchaseDao.findByProformaIdWithLines(pf.getId())
                .stream().map(ProformaPurchaseDraftReader::source).toList();
        List<ClientPaymentDto.PurchaseDraftDay> days = dayDao.findByProformaId(pf.getId()).stream()
                .map(d -> new ClientPaymentDto.PurchaseDraftDay(d.getPurchaseDay(), d.getClientGrossOverride()))
                .sorted(Comparator.comparing(ClientPaymentDto.PurchaseDraftDay::day)).toList();
        return block.withPurchaseDraft(new ClientPaymentDto.PurchaseDraft(pf.getPurchaseMode(),
                pf.getVatRate() == null ? null : pf.getVatRate().getId(), pf.getMarkupPercent(), sources, days));
    }

    private static ClientPaymentDto.PurchaseDraftSource source(ClientProformaPurchaseEntity s) {
        ProcurementLineEntity l = s.getProcurementLine();
        return new ClientPaymentDto.PurchaseDraftSource(l.getId(), ProformaFromPurchasesService.purchaseDay(l),
                l.getRawName(), ProformaFromPurchasesService.quantity(l), l.getUnitHint(),
                ProformaFromPurchasesService.purchaseGross(l), s.getClientGrossOverride());
    }
}
