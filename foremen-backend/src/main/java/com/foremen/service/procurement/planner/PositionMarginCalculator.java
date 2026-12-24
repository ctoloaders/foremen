package com.foremen.service.procurement.planner;

import java.math.BigDecimal;

import com.foremen.service.estimate.margins.Margin;
import com.foremen.service.estimate.margins.MarginCostService;

/**
 * Pure per-position margin (FOR-11-01, Requirement 4.2).
 *
 * <p>Revenue is the sale line net; cost is {@code round2(unitPurchaseNet × qty)} only, where the unit
 * purchase price is the actual price when set, otherwise the planned one. FOR-11-07b Round 15 #2: the
 * delivery cost is not part of the margin, so the builder preview, board, planner and proforma agree.
 * The margin itself comes from {@link MarginCostService#materialMargin}.
 */
public final class PositionMarginCalculator {

    private PositionMarginCalculator() {
    }

    /**
     * @param saleUnitNet       sale unit price net; {@code null} ⇒ unavailable
     * @param actualUnit        actual purchase unit price net, preferred when set
     * @param plannedUnit       planned purchase unit price net, used when {@code actualUnit} is {@code null}
     * @param quantity          position quantity; {@code null} ⇒ unavailable
     * @param deliveryCostShare ignored: the delivery is not part of the margin (FOR-11-07b Round 15 #2); the
     *                          parameter stays so callers that show the share separately are unchanged
     * @return the margin, or {@link Margin#UNAVAILABLE} when revenue or both purchase prices are missing;
     *         the percentage is {@code null} for zero revenue
     */
    public static Margin margin(BigDecimal saleUnitNet, BigDecimal actualUnit, BigDecimal plannedUnit,
                                BigDecimal quantity, BigDecimal deliveryCostShare) {
        PositionMoneyMath.Line sale = PositionMoneyMath.saleLine(saleUnitNet, quantity, null);
        BigDecimal purchaseUnit = actualUnit != null ? actualUnit : plannedUnit;
        BigDecimal purchaseNet = PositionMoneyMath.purchaseNet(purchaseUnit, quantity);
        if (sale == null || purchaseNet == null) {
            return Margin.UNAVAILABLE;
        }
        return MarginCostService.materialMargin(sale.net(), purchaseNet);
    }
}
