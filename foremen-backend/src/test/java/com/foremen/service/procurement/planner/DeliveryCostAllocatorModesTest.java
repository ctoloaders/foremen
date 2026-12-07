package com.foremen.service.procurement.planner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.foremen.exception.ForemenApiException;
import com.foremen.service.procurement.externalorder.DeliveryAllocation;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * FOR-11-07b task 2.5 (R11.5, R21.5): the mode and exclusion overload of {@link DeliveryCostAllocator}.
 *
 * <p><b>Validates: Requirements 11.5, 21.5</b>
 */
class DeliveryCostAllocatorModesTest {

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    private static BigDecimal sum(List<BigDecimal> xs) {
        return xs.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    // --- pin: the old call and the omitted fields give today's result ---

    @Test
    void proportionalWithoutExclusionsEqualsTheOldMethod() {
        List<BigDecimal> weights = List.of(bd("10.00"), bd("25.50"), bd("0"), bd("7.33"));
        List<BigDecimal> old = DeliveryCostAllocator.allocate(bd("99.99"), weights);
        assertThat(DeliveryCostAllocator.allocate(bd("99.99"), weights, DeliveryAllocation.PROPORTIONAL, null))
                .containsExactlyElementsOf(old);
        assertThat(DeliveryCostAllocator.allocate(bd("99.99"), weights, null, List.of(false, false, false, false)))
                .containsExactlyElementsOf(old);
    }

    @Test
    void pinnedOldResultsStayTheSame() {
        List<BigDecimal> shares = DeliveryCostAllocator.allocate(bd("100.00"), List.of(bd("1"), bd("1"), bd("1")));
        assertThat(shares).containsExactly(bd("33.34"), bd("33.33"), bd("33.33"));
        assertThat(DeliveryCostAllocator.allocate(bd("0.10"), List.of(bd("1"), bd("2"))))
                .containsExactly(bd("0.03"), bd("0.07"));
    }

    // --- EQUAL / exclusions ---

    @Test
    void equalSplitsByLineCountAndLastLineAbsorbsTheRemainder() {
        List<BigDecimal> shares = DeliveryCostAllocator.allocate(bd("100.00"),
                List.of(bd("500"), bd("1"), bd("40")), DeliveryAllocation.EQUAL, null);
        assertThat(shares).containsExactly(bd("33.33"), bd("33.33"), bd("33.34"));
    }

    @Test
    void excludedLineGetsZeroAndIsLeftOutOfTheProportionalBase() {
        List<BigDecimal> shares = DeliveryCostAllocator.allocate(bd("30.00"),
                List.of(bd("100"), bd("900"), bd("100")), DeliveryAllocation.PROPORTIONAL,
                List.of(false, true, false));
        assertThat(shares).containsExactly(bd("15.00"), bd("0.00"), bd("15.00"));
    }

    @Test
    void excludedLineIsLeftOutOfTheEqualCount() {
        List<BigDecimal> shares = DeliveryCostAllocator.allocate(bd("10.00"),
                List.of(bd("1"), bd("1"), bd("1")), DeliveryAllocation.EQUAL, List.of(true, false, false));
        assertThat(shares).containsExactly(bd("0.00"), bd("5.00"), bd("5.00"));
    }

    @Test
    void noEligibleLineGivesAllZero() {
        for (DeliveryAllocation mode : DeliveryAllocation.values()) {
            assertThat(DeliveryCostAllocator.allocate(bd("10.00"), List.of(bd("1"), bd("2")), mode,
                    List.of(true, true))).containsExactly(bd("0.00"), bd("0.00"));
        }
    }

    @Test
    void parseAcceptsKnownModesAndRejectsUnknown() {
        assertThat(DeliveryAllocation.parse(null)).isNull();
        assertThat(DeliveryAllocation.parse(" ")).isNull();
        assertThat(DeliveryAllocation.parse("equal")).isEqualTo(DeliveryAllocation.EQUAL);
        assertThatThrownBy(() -> DeliveryAllocation.parse("RANDOM"))
                .isInstanceOfSatisfying(ForemenApiException.class,
                        e -> assertThat(e.getMessageCode()).isEqualTo(DeliveryAllocation.INVALID));
    }

    // --- properties ---

    @Provide
    Arbitrary<BigDecimal> totals() {
        return Arbitraries.longs().between(-500_000L, 500_000L).map(c -> BigDecimal.valueOf(c, 2));
    }

    @Provide
    Arbitrary<List<BigDecimal>> weights() {
        return Arbitraries.longs().between(0L, 100_000L).map(c -> BigDecimal.valueOf(c, 2)).list()
                .ofMinSize(1).ofMaxSize(12);
    }

    @Provide
    Arbitrary<DeliveryAllocation> modes() {
        return Arbitraries.of(DeliveryAllocation.values());
    }

    private static List<Boolean> flags(List<BigDecimal> weights, long seed) {
        List<Boolean> f = new ArrayList<>();
        for (int i = 0; i < weights.size(); i++) {
            f.add(((seed >> (i % 60)) & 1L) == 1L);
        }
        return f;
    }

    @Property
    void sharesSumToTotalAndExcludedGetZero(@ForAll("totals") BigDecimal total,
                                            @ForAll("weights") List<BigDecimal> weights,
                                            @ForAll("modes") DeliveryAllocation mode,
                                            @ForAll long seed) {
        List<Boolean> excluded = flags(weights, seed);
        List<BigDecimal> shares = DeliveryCostAllocator.allocate(total, weights, mode, excluded);
        boolean anyEligible = excluded.stream().anyMatch(e -> !e);
        assertThat(shares).hasSize(weights.size());
        for (int i = 0; i < shares.size(); i++) {
            assertThat(shares.get(i).scale()).isEqualTo(2);
            if (excluded.get(i)) {
                assertThat(shares.get(i)).isEqualByComparingTo("0");
            }
        }
        assertThat(sum(shares)).isEqualByComparingTo(anyEligible ? total : BigDecimal.ZERO);
    }

    @Property
    void equalSharesDifferByAtMostOneCent(@ForAll("totals") BigDecimal total,
                                          @ForAll("weights") List<BigDecimal> weights,
                                          @ForAll long seed) {
        List<Boolean> excluded = flags(weights, seed);
        List<BigDecimal> shares = DeliveryCostAllocator.allocate(total, weights, DeliveryAllocation.EQUAL, excluded);
        List<BigDecimal> eligible = new ArrayList<>();
        for (int i = 0; i < shares.size(); i++) {
            if (!excluded.get(i)) {
                eligible.add(shares.get(i));
            }
        }
        if (eligible.isEmpty()) {
            return;
        }
        BigDecimal max = eligible.stream().max(BigDecimal::compareTo).orElseThrow();
        BigDecimal min = eligible.stream().min(BigDecimal::compareTo).orElseThrow();
        assertThat(max.subtract(min)).isLessThanOrEqualTo(new BigDecimal("0.01"));
    }

    @Property
    void proportionalWithoutExclusionsKeepsTheOldResult(@ForAll("totals") BigDecimal total,
                                                        @ForAll("weights") List<BigDecimal> weights) {
        assertThat(DeliveryCostAllocator.allocate(total, weights, DeliveryAllocation.PROPORTIONAL, null))
                .containsExactlyElementsOf(DeliveryCostAllocator.allocate(total, weights));
    }
}
