package com.foremen.service.procurement.proforma;

import java.math.BigDecimal;

import com.foremen.service.procurement.planner.PositionMoneyMath;

/**
 * FOR-11-07 (R13.1): adds the optional delivery charge to the totals of the position lines. The charge is
 * one more sale line (quantity 1) priced by {@link PositionMoneyMath}, so net, VAT and gross follow the
 * same rounding as every other line. Pure; touches no position.
 */
public final class ProformaTotalsCalculator {

    private ProformaTotalsCalculator() {
    }

    /** The delivery line amounts, or {@code null} when there is no charge (null, zero or no rate). */
    public static PositionMoneyMath.Line deliveryLine(BigDecimal deliveryNet, BigDecimal vatRatePercent) {
        if (deliveryNet == null || deliveryNet.signum() <= 0 || vatRatePercent == null) {
            return null;
        }
        return PositionMoneyMath.saleLine(deliveryNet, BigDecimal.ONE, vatRatePercent);
    }

    /** {@code positions} plus the delivery line; equals {@code positions} when there is no charge. */
    public static PositionMoneyMath.Totals withDelivery(PositionMoneyMath.Totals positions,
                                                        BigDecimal deliveryNet, BigDecimal vatRatePercent) {
        PositionMoneyMath.Line d = deliveryLine(deliveryNet, vatRatePercent);
        if (d == null) {
            return positions;
        }
        return new PositionMoneyMath.Totals(positions.net().add(d.net()), positions.vat().add(d.vat()),
                positions.gross().add(d.gross()));
    }
}
