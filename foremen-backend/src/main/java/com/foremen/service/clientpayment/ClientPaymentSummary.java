package com.foremen.service.clientpayment;

import java.math.BigDecimal;

/**
 * FOR-11-06 (R2.2): totals of the filtered client-payment set (not of the current page).
 *
 * <p>FOR-11-07b (R4.3, R21.4) additive Proformas KPIs over the same set; stored statuses DRAFT, CANCELLED and
 * (works) PENDING are not "issued":
 * <ul>
 *   <li>{@code issuedCount} / {@code issuedGross}: issued payments and their gross total;</li>
 *   <li>{@code paidCount} / {@code paidTotalGross}: payments in status PAID and their gross total;</li>
 *   <li>{@code toBePaidCount} / {@code toBePaidGross}: issued, not PAID payments and the unpaid remainder
 *       ({@code amountGross - paidGross});</li>
 *   <li>{@code deliveryChargedNet} / {@code deliveryChargedGross}: client delivery charge of issued materials
 *       proformas (gross = net + VAT of the charge's rate).</li>
 * </ul>
 */
public record ClientPaymentSummary(long count, BigDecimal amountGross, BigDecimal paidGross,
                                   BigDecimal remainingGross,
                                   long issuedCount, BigDecimal issuedGross,
                                   long paidCount, BigDecimal paidTotalGross,
                                   long toBePaidCount, BigDecimal toBePaidGross,
                                   BigDecimal deliveryChargedNet, BigDecimal deliveryChargedGross) {

    /** The shape before the Proformas KPIs: the additional fields are zero. */
    public ClientPaymentSummary(long count, BigDecimal amountGross, BigDecimal paidGross,
                                BigDecimal remainingGross) {
        this(count, amountGross, paidGross, remainingGross, 0L, BigDecimal.ZERO, 0L, BigDecimal.ZERO, 0L,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
    }
}
