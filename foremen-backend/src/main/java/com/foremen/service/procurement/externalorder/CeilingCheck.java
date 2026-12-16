package com.foremen.service.procurement.externalorder;

import java.math.BigDecimal;

import com.foremen.dao.model.PurchasePositionEntity;

/**
 * FOR-11-03 (R12.4): the ceiling of the purchase net unit price. FOR-11-03 bug-report R5 #17: the client pays
 * the proforma gross, so the purchase net may reach the sale net plus the sale VAT (unit level; the delivery is
 * checked on the whole supply in the builder).
 */
public final class CeilingCheck {

    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private CeilingCheck() {
    }

    /** True when the purchase price is strictly above the sale price; a missing sale price never exceeds. */
    public static boolean exceeds(BigDecimal unitPurchaseNet, BigDecimal salePrice) {
        if (unitPurchaseNet == null || salePrice == null) {
            return false;
        }
        return unitPurchaseNet.compareTo(salePrice) > 0;
    }

    /** True when the purchase net is above the sale gross (sale net x (1 + sale VAT %)); no VAT = net. */
    public static boolean exceeds(BigDecimal unitPurchaseNet, BigDecimal salePrice, BigDecimal saleVatPercent) {
        if (unitPurchaseNet == null || salePrice == null) {
            return false;
        }
        BigDecimal vat = saleVatPercent == null ? BigDecimal.ZERO : saleVatPercent;
        BigDecimal gross = salePrice.multiply(BigDecimal.ONE.add(vat.divide(HUNDRED)));
        return unitPurchaseNet.compareTo(gross) > 0;
    }

    /** The sale VAT % of a position, or null. */
    public static BigDecimal saleVatOf(PurchasePositionEntity p) {
        return p == null || p.getSaleVatRate() == null ? null : p.getSaleVatRate().getRate();
    }
}
