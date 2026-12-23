package com.foremen.service.estimate;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** FOR-05-16 (R4.1, R4.2): the shared water-fill. */
class WaterFillTest {

    private static WaterFill.Need<Long> need(long key, String value) {
        return new WaterFill.Need<>(key, new BigDecimal(value));
    }

    @Test
    void tenOverNeeds6_4_3_fillsSmallestFirst() {
        Map<Long, BigDecimal> result =
                WaterFill.allocate(List.of(need(1, "6"), need(2, "4"), need(3, "3")), new BigDecimal("10"));

        assertThat(result.get(3L)).isEqualByComparingTo("3");
        assertThat(result.get(2L)).isEqualByComparingTo("4");
        assertThat(result.get(1L)).isEqualByComparingTo("3");
        assertThat(result.keySet()).containsExactly(3L, 2L, 1L);
    }

    @Test
    void totalAboveSumOfNeedsCapsAtNeedAndDiscardsLeftover() {
        Map<Long, BigDecimal> result =
                WaterFill.allocate(List.of(need(1, "2"), need(2, "5")), new BigDecimal("100"));

        assertThat(result.get(1L)).isEqualByComparingTo("2");
        assertThat(result.get(2L)).isEqualByComparingTo("5");
    }

    @Test
    void equalNeedsTieBreakByKey_andExhaustedTotalLeavesLaterRoomsOut() {
        Map<Long, BigDecimal> result =
                WaterFill.allocate(List.of(need(7, "4"), need(3, "4")), new BigDecimal("5"));

        assertThat(result.get(3L)).isEqualByComparingTo("4");
        assertThat(result.get(7L)).isEqualByComparingTo("1");
    }

    @Test
    void zeroTotalOrZeroNeedGivesNothing() {
        assertThat(WaterFill.allocate(List.of(need(1, "3")), BigDecimal.ZERO)).isEmpty();
        assertThat(WaterFill.allocate(List.of(need(1, "0")), BigDecimal.TEN)).isEmpty();
    }
}
