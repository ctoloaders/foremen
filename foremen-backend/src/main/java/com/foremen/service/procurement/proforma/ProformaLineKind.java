package com.foremen.service.procurement.proforma;

/** FOR-06-14 (R3.7): kind of a proforma row, stored as VARCHAR in {@code client_proforma_lines.kind}. */
public enum ProformaLineKind {
    POSITION,
    PURCHASE,
    PURCHASE_DAY
}
