package com.foremen.service.procurement.proforma;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.foremen.service.procurement.planner.PositionMoneyMath;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * FOR-11-07 task 2.2 (R4.2, R13.1, R15.1): the proforma totals include the delivery charge.
 *
 * <p>**Validates: Requirements 4.2, 13.1, 15.1**
 */
class ProformaTotalsCalculatorTest {

    private static final BigDecimal NET_100 = new BigDecimal("100.00");

    @Provide
    Arbitrary<BigDecimal> money() {
        return Arbitraries.bigDecimals().between(BigDecimal.ZERO, new BigDecimal("100000")).ofScale(2);
    }

    @Provide
    Arbitrary<BigDecimal> positiveMoney() {
        return Arbitraries.bigDecimals().between(new BigDecimal("0.01"), new BigDecimal("100000")).ofScale(2);
    }

    @Provide
    Arbitrary<BigDecimal> vat() {
        return Arbitraries.of(new BigDecimal("0"), new BigDecimal("5"), new BigDecimal("8"), new BigDecimal("23"));
    }

    @Provide
    Arbitrary<PositionMoneyMath.Totals> positions() {
        return money().flatMap(n -> vat().map(v -> {
            BigDecimal vatAmount = n.multiply(v).divide(BigDecimal.valueOf(100), 2, java.math.RoundingMode.HALF_UP);
            return new PositionMoneyMath.Totals(n, vatAmount, n.add(vatAmount));
        }));
    }

    /** Totals with a charge equal the position totals plus the delivery line; gross stays net + VAT. */
    @Property
    void totalsIncludeTheCharge(@ForAll("positions") PositionMoneyMath.Totals positions,
                                @ForAll("positiveMoney") BigDecimal deliveryNet,
                                @ForAll("vat") BigDecimal rate) {
        PositionMoneyMath.Line delivery = PositionMoneyMath.saleLine(deliveryNet, BigDecimal.ONE, rate);

        PositionMoneyMath.Totals totals = ProformaTotalsCalculator.withDelivery(positions, deliveryNet, rate);

        assertThat(totals.net()).isEqualByComparingTo(positions.net().add(delivery.net()));
        assertThat(totals.vat()).isEqualByComparingTo(positions.vat().add(delivery.vat()));
        assertThat(totals.gross()).isEqualByComparingTo(positions.gross().add(delivery.gross()));
        assertThat(totals.gross()).isEqualByComparingTo(totals.net().add(totals.vat()));
        assertThat(totals.gross()).isGreaterThan(positions.gross());
    }

    /** No charge (null, zero, or no rate) leaves the totals unchanged. */
    @Property
    void noChargeLeavesTotalsUnchanged(@ForAll("positions") PositionMoneyMath.Totals positions,
                                       @ForAll("vat") BigDecimal rate) {
        assertThat(ProformaTotalsCalculator.withDelivery(positions, null, rate)).isSameAs(positions);
        assertThat(ProformaTotalsCalculator.withDelivery(positions, BigDecimal.ZERO, rate)).isSameAs(positions);
        assertThat(ProformaTotalsCalculator.withDelivery(positions, NET_100, null)).isSameAs(positions);
    }

    /** The charge is priced like a quantity-1 sale line, so the totals equal the sum of all rounded lines. */
    @Property
    void totalsEqualSumOfRoundedLines(@ForAll("positiveMoney") BigDecimal linePrice,
                                      @ForAll("vat") BigDecimal lineRate,
                                      @ForAll("positiveMoney") BigDecimal deliveryNet,
                                      @ForAll("vat") BigDecimal deliveryRate) {
        PositionMoneyMath.Line line = PositionMoneyMath.saleLine(linePrice, BigDecimal.ONE, lineRate);
        PositionMoneyMath.Line delivery = PositionMoneyMath.saleLine(deliveryNet, BigDecimal.ONE, deliveryRate);

        PositionMoneyMath.Totals viaCalculator = ProformaTotalsCalculator.withDelivery(
                PositionMoneyMath.sum(List.of(line)), deliveryNet, deliveryRate);

        assertThat(viaCalculator).isEqualTo(PositionMoneyMath.sum(List.of(line, delivery)));
    }

    @Test
    void chargeOf100At23PercentAddsNet100Vat23Gross123() {
        PositionMoneyMath.Totals positions = new PositionMoneyMath.Totals(
                new BigDecimal("200.00"), new BigDecimal("16.00"), new BigDecimal("216.00"));

        PositionMoneyMath.Totals totals = ProformaTotalsCalculator.withDelivery(positions, NET_100,
                new BigDecimal("23"));

        assertThat(totals.net()).isEqualByComparingTo("300.00");
        assertThat(totals.vat()).isEqualByComparingTo("39.00");
        assertThat(totals.gross()).isEqualByComparingTo("339.00");
    }

    @Test
    void deliveryLineIsNullWithoutAPositiveNetOrARate() {
        assertThat(ProformaTotalsCalculator.deliveryLine(null, new BigDecimal("23"))).isNull();
        assertThat(ProformaTotalsCalculator.deliveryLine(BigDecimal.ZERO, new BigDecimal("23"))).isNull();
        assertThat(ProformaTotalsCalculator.deliveryLine(NET_100, null)).isNull();
        assertThat(ProformaTotalsCalculator.deliveryLine(NET_100, new BigDecimal("23")).gross())
                .isEqualByComparingTo("123.00");
    }
}
