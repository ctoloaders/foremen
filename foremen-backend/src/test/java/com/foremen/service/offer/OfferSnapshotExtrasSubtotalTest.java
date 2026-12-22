package com.foremen.service.offer;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

/** FOR-05-07 bug #33: the offer shows the package lump sum and the rows outside the package separately. */
class OfferSnapshotExtrasSubtotalTest {

    private static OfferSnapshot.Row row(String qty, String price, Boolean covered) {
        return new OfferSnapshot.Row(1L, "r", "p", "m2", "m2", "m2", new BigDecimal(qty), new BigDecimal(price),
                null, null, null, List.of(), null, null, null, 1, 1L, covered);
    }

    private static OfferSnapshot snapshot(BigDecimal packageSubtotal, OfferSnapshot.Row... rows) {
        return new OfferSnapshot(2, "2026-12-22", new BigDecimal("8"), BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, List.of(), List.of(new OfferSnapshot.Group(1L, "g", "g", List.of(rows))),
                null, null, null, packageSubtotal);
    }

    @Test
    void sumsOnlyRowsOutsideThePackage() {
        OfferSnapshot s = snapshot(new BigDecimal("5751.46"),
                row("2", "100", true), row("3", "10", false), row("1", "5.5", null));
        assertThat(OfferSnapshotTotals.extrasSubtotal(s)).isEqualByComparingTo("35.50");
    }

    @Test
    void nullWithoutPackage() {
        assertThat(OfferSnapshotTotals.extrasSubtotal(snapshot(null, row("1", "1", false)))).isNull();
    }
}
