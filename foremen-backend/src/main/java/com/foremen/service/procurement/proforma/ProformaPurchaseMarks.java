package com.foremen.service.procurement.proforma;

import jakarta.persistence.EntityManager;

/**
 * FOR-06-14 (R3.12): releases the purchase lines of a Materials_Draft when the proforma is cancelled or the
 * draft is deleted. Clears {@code procurement_lines.client_proforma_id} and deletes the row links, the
 * sources and the day overrides, so the lines are selectable again. Runs in the caller's transaction.
 */
final class ProformaPurchaseMarks {

    private ProformaPurchaseMarks() {
    }

    /** Pending changes are flushed first; the bulk statements run in FK order (links, sources, days, mark). */
    static void clear(EntityManager em, Long proformaId) {
        em.flush();
        em.createQuery("DELETE FROM ClientProformaLinePurchaseEntity l WHERE l.id.proformaLineId IN "
                + "(SELECT x.id FROM ClientProformaLineEntity x WHERE x.proforma.id = :id)")
                .setParameter("id", proformaId).executeUpdate();
        em.createQuery("UPDATE ProcurementLineEntity l SET l.clientProformaId = null "
                + "WHERE l.clientProformaId = :id").setParameter("id", proformaId).executeUpdate();
        em.createQuery("DELETE FROM ClientProformaPurchaseEntity s WHERE s.proforma.id = :id")
                .setParameter("id", proformaId).executeUpdate();
        em.createQuery("DELETE FROM ClientProformaPurchaseDayEntity d WHERE d.id.proformaId = :id")
                .setParameter("id", proformaId).executeUpdate();
    }
}
