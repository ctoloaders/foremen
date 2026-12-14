package com.foremen.service.gdriveimport.writer;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * FOR-05-04b task 4.8 - the room split and the period of an imported work report.
 *
 * <p>Validates: Requirements 10.3, 10.4
 */
class WorkReportRoomSplitPropertyTest {

    @Provide
    Arbitrary<BigDecimal> quantities() {
        return Arbitraries.bigDecimals().between(new BigDecimal("0.001"), new BigDecimal("100000"))
                .ofScale(3);
    }

    @Provide
    Arbitrary<List<BigDecimal>> weights() {
        return Arbitraries.bigDecimals().between(new BigDecimal("0.01"), new BigDecimal("5000")).ofScale(2)
                .list().ofMinSize(1).ofMaxSize(12);
    }

    @Property
    void sharesAddUpToTheQuantity(@ForAll("quantities") BigDecimal qty, @ForAll("weights") List<BigDecimal> weights) {
        List<BigDecimal> shares = WorkReportsSectionWriter.split(qty, weights);

        assertThat(shares).hasSameSizeAs(weights);
        assertThat(shares.stream().reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo(qty);
        assertThat(shares).allSatisfy(s -> assertThat(s.signum()).isGreaterThanOrEqualTo(0));
    }

    @Property
    void everyRoomButTheLastGetsItsRoundedDownProportionalShare(@ForAll("quantities") BigDecimal qty,
                                                               @ForAll("weights") List<BigDecimal> weights) {
        List<BigDecimal> shares = WorkReportsSectionWriter.split(qty, weights);
        BigDecimal sum = weights.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        for (int i = 0; i < weights.size() - 1; i++) {
            BigDecimal exact = qty.multiply(weights.get(i)).divide(sum, 3, RoundingMode.DOWN);
            assertThat(shares.get(i)).isEqualByComparingTo(exact);
        }
    }

    @Test
    void remainderGoesToTheLastRoom() {
        List<BigDecimal> shares = WorkReportsSectionWriter.split(new BigDecimal("10.000"),
                List.of(BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE));

        assertThat(shares).extracting(BigDecimal::toPlainString).containsExactly("3.333", "3.333", "3.334");
    }

    @Test
    void singleRoomTakesTheWholeQuantity() {
        List<BigDecimal> shares = WorkReportsSectionWriter.split(new BigDecimal("7.5"), List.of(new BigDecimal("2")));

        assertThat(shares).hasSize(1);
        assertThat(shares.get(0)).isEqualByComparingTo("7.5");
    }

    @Test
    void periodIsTheCategoryWindowClippedToToday() {
        LocalDate today = LocalDate.of(2026, 3, 10);

        assertThat(WorkReportsSectionWriter.clipPeriod(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 5), null,
                today)).containsExactly(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 5));
        assertThat(WorkReportsSectionWriter.clipPeriod(LocalDate.of(2026, 3, 5), LocalDate.of(2026, 3, 20), null,
                today)).containsExactly(LocalDate.of(2026, 3, 5), today);
        // A window that starts in the future collapses to today.
        assertThat(WorkReportsSectionWriter.clipPeriod(LocalDate.of(2026, 4, 1), LocalDate.of(2026, 4, 9), null,
                today)).containsExactly(today, today);
    }

    @Test
    void categoryWithoutDatesUsesTheProjectStart() {
        LocalDate today = LocalDate.of(2026, 3, 10);
        LocalDate start = LocalDate.of(2026, 2, 1);

        assertThat(WorkReportsSectionWriter.clipPeriod(null, null, start, today)).containsExactly(start, start);
        assertThat(WorkReportsSectionWriter.clipPeriod(null, null, null, today)).containsExactly(today, today);
    }
}
