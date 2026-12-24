package com.foremen.service.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

/** FOR-06-07 bug-report R3 #1: the contract split 10/40/45/5 and its due dates. */
class ContractScheduleTemplateTest {

    @Test
    void sharesSumTo100() {
        BigDecimal sum = ContractScheduleTemplate.SHARES.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(ContractScheduleTemplate.SHARES).hasSize(4);
        assertThat(sum).isEqualByComparingTo("100");
    }

    @Test
    void datesFollowSigningStartMidpointAndEnd() {
        List<LocalDate> dates = ContractScheduleTemplate.dates(
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 10), LocalDate.of(2026, 3, 10));
        // span 59 days, midpoint = start + 29 days = 2026-02-08
        assertThat(dates).containsExactly(
                LocalDate.of(2026, 1, 4),
                LocalDate.of(2026, 1, 15),
                LocalDate.of(2026, 2, 11),
                LocalDate.of(2026, 3, 13));
    }

    @Test
    void datesAreNonDecreasingWhenSigningIsLate() {
        List<LocalDate> dates = ContractScheduleTemplate.dates(
                LocalDate.of(2026, 2, 1), LocalDate.of(2026, 1, 10), LocalDate.of(2026, 1, 12));
        assertThat(dates).isSorted();
        assertThat(dates.get(1)).isEqualTo(LocalDate.of(2026, 2, 4));
    }
}
