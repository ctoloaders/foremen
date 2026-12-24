package com.foremen.service.procurement;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * The one place of the shop price model (FOR-11-00 bug-report Round 2 #1, user decision 2026-12-24).
 *
 * <p>The shop prints a gross price B. The purchase net is {@code NZ = round2(B / (1 + shopVat))}, the shop VAT
 * being {@link #SHOP_VAT_PERCENT} (23 %). The client gross is {@code BZK = round2(NZ * (1 + saleVat))}, where the
 * sale VAT is the project VAT or the one chosen on the position. Each step rounds HALF_UP to 2 places before the
 * next one: 499,95 -> 406,46 -> 438,98 at 8 %. All VAT arguments are percentages (23, 8). A {@code null} amount
 * gives {@code null}; a {@code null} VAT is treated as 0.
 */
public final class ShopPriceMath {

    /** The VAT the shop prints in its gross price. */
    public static final BigDecimal SHOP_VAT_PERCENT = new BigDecimal("23");

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private ShopPriceMath() {
    }

    /** Purchase net from the shop gross at the shop VAT (23 %). */
    public static BigDecimal netFromShopGross(BigDecimal shopGross) {
        return netFromGross(shopGross, SHOP_VAT_PERCENT);
    }

    /** {@code round2(gross / (1 + vat/100))}. */
    public static BigDecimal netFromGross(BigDecimal gross, BigDecimal vatPercent) {
        if (gross == null) {
            return null;
        }
        return gross.divide(factor(vatPercent), 2, RoundingMode.HALF_UP);
    }

    /** {@code round2(net * (1 + vat/100))}. */
    public static BigDecimal grossFromNet(BigDecimal net, BigDecimal vatPercent) {
        if (net == null) {
            return null;
        }
        return net.multiply(factor(vatPercent)).setScale(2, RoundingMode.HALF_UP);
    }

    /** The shop gross of a purchase net: {@code grossFromNet(net, 23)}. */
    public static BigDecimal shopGrossFromNet(BigDecimal purchaseNet) {
        return grossFromNet(purchaseNet, SHOP_VAT_PERCENT);
    }

    /** Client gross (BZK) of a shop gross: shop gross -> purchase net (rounded) -> sale gross. */
    public static BigDecimal clientGrossFromShopGross(BigDecimal shopGross, BigDecimal saleVatPercent) {
        return grossFromNet(netFromShopGross(shopGross), saleVatPercent);
    }

    /** Rounds to 2 places HALF_UP. */
    public static BigDecimal round2(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal factor(BigDecimal vatPercent) {
        BigDecimal vat = vatPercent == null ? BigDecimal.ZERO : vatPercent;
        return BigDecimal.ONE.add(vat.divide(HUNDRED));
    }
}
