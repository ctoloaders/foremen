package com.foremen.service.gdriveimport.validate;

import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel.*;
import com.foremen.service.gdriveimport.parse.ParseResult;
import net.jqwik.api.*;
import net.jqwik.api.constraints.IntRange;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * FOR-05-04b task 3.5 - properties of the validators: sum identity always passes, a difference
 * equal to the tolerance passes, one cent beyond fails.
 *
 * <p><b>Validates: Requirements 7.1, 7.2, 7.4, 12.5</b>
 */
class ValidatorTolerancePropertyTest {

    private static final Tolerances TOL = new Tolerances(new BigDecimal("1.00"), new BigDecimal("0.01"));

    private static ValidationContext rozliczenie(List<BigDecimal> amounts, BigDecimal declared) {
        List<Payment> payments = amounts.stream()
                .map(a -> new Payment("p", new PaymentAmounts(null, null, null, null, a), null, null, null, null, 1))
                .toList();
        RozliczenieData data = new RozliczenieData(
                new RozliczenieSummary(null, null, null, null, declared, null, null), payments);
        return new ValidationContext(
                Map.of(ParseGroup.ROZLICZENIE, new ParseResult(ParseGroup.ROZLICZENIE, 1, true, data, List.of())), TOL);
    }

    @Provide
    Arbitrary<List<BigDecimal>> moneyLists() {
        return Arbitraries.longs().between(-10_000_000L, 10_000_000L)
                .map(c -> BigDecimal.valueOf(c, 2)).list().ofMinSize(0).ofMaxSize(15);
    }

    @Property
    void sumIdentityPasses(@ForAll("moneyLists") List<BigDecimal> amounts) {
        BigDecimal total = amounts.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(new RozliczenieTotals().validate(rozliczenie(amounts, total)).status())
                .isEqualTo(ValidationStatus.PASS);
    }

    @Property
    void toleranceEdgeIsInclusive(@ForAll("moneyLists") List<BigDecimal> amounts, @ForAll boolean negative) {
        BigDecimal total = amounts.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal shift = negative ? TOL.money().negate() : TOL.money();
        BigDecimal beyond = shift.add(negative ? new BigDecimal("-0.01") : new BigDecimal("0.01"));
        assertThat(new RozliczenieTotals().validate(rozliczenie(amounts, total.add(shift))).status())
                .isEqualTo(ValidationStatus.PASS);
        assertThat(new RozliczenieTotals().validate(rozliczenie(amounts, total.add(beyond))).status())
                .isEqualTo(ValidationStatus.FAIL);
    }

    @Property
    void floorSumQuantityEdge(@ForAll @IntRange(min = 0, max = 20) int rooms,
                              @ForAll @IntRange(min = 1, max = 99999) int cents) {
        List<Room> list = new ArrayList<>();
        BigDecimal sum = BigDecimal.ZERO;
        for (int i = 0; i < rooms; i++) {
            BigDecimal a = BigDecimal.valueOf(cents + i, 2);
            sum = sum.add(a);
            list.add(new Room("r" + i, null, "B", 1, metrics(a)));
        }
        assertThat(status(list, sum)).isEqualTo(ValidationStatus.PASS);
        assertThat(status(list, sum.add(new BigDecimal("0.01")))).isEqualTo(ValidationStatus.PASS);
        assertThat(status(list, sum.add(new BigDecimal("0.02")))).isEqualTo(ValidationStatus.FAIL);
    }

    private static ValidationStatus status(List<Room> rooms, BigDecimal declared) {
        WymiaryData data = new WymiaryData(rooms, metrics(declared), null, null);
        return new WymiaryFloorSum().validate(new ValidationContext(
                Map.of(ParseGroup.WYMIARY, new ParseResult(ParseGroup.WYMIARY, 1, true, data, List.of())), TOL)).status();
    }

    private static RoomMetrics metrics(BigDecimal floor) {
        return new RoomMetrics(floor, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }
}
