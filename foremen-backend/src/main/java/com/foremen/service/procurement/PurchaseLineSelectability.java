package com.foremen.service.procurement;

import java.math.BigDecimal;

/**
 * FOR-06-14 (R1.2, R1.3, R1.7, R3.9): whether a purchase line can go into a client proforma.
 * Pure: the caller resolves the package-consumption material id and passes it in.
 */
public enum PurchaseLineSelectability {
    /** No proforma, not package consumption, has a price. */
    SELECTABLE,
    /** Already in a proforma (draft or issued). */
    INVOICED,
    /** Matched to the package-marked construction material (FOR-05-16). */
    PACKAGE,
    /** Neither unit price nor line total is known. */
    NO_PRICE;

    /**
     * @param clientProformaId  the line's proforma mark, or null
     * @param matchedMaterialId the line's matched construction material id, or null
     * @param packageMaterialId the id of the package-consumption material, or null when none exists
     * @param unitPrice         the line's unit price, or null
     * @param lineTotal         the line's total, or null
     * @return the selectability of the line
     */
    public static PurchaseLineSelectability evaluate(Long clientProformaId, Long matchedMaterialId,
                                                     Long packageMaterialId, BigDecimal unitPrice,
                                                     BigDecimal lineTotal) {
        if (clientProformaId != null) {
            return INVOICED;
        }
        if (matchedMaterialId != null && matchedMaterialId.equals(packageMaterialId)) {
            return PACKAGE;
        }
        if (unitPrice == null && lineTotal == null) {
            return NO_PRICE;
        }
        return SELECTABLE;
    }
}
