package com.foremen.service.gdriveimport.writer;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import com.foremen.dao.model.PositionStatus;
import com.foremen.service.gdriveimport.parse.ParseModel.DeliveryRow;

/**
 * FOR-05-04b task 4.11 - the status map of {@code Harmonogram dostaw} and the small pure rules of the
 * deliveries writer (order key, quantity unit, prices, dates).
 *
 * <p>Validates: Requirements 13.2, 13.3, 13.4
 */
class DeliveryStatusMapTest {

    @ParameterizedTest
    @CsvSource({
            "Dostarczone, RECEIVED",
            "dostarczone, RECEIVED",
            "  Zamowione , ORDERED",
            "Zamówione, ORDERED",
            "Rezygnacja, CANCELLED",
            "Oczekuje akceptacji, PLANNED",
            "Oczekuje   akceptacji, PLANNED",
            "Nowe, PLANNED",
            "Weryfikacja, PLANNED"})
    void knownStatusesMapToTheirStage(String text, PositionStatus expected) {
        DeliveryStatusMap.Mapped mapped = DeliveryStatusMap.map(text);

        assertThat(mapped.status()).isEqualTo(expected);
        assertThat(mapped.recognized()).isTrue();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void emptyStatusIsPlannedAndRecognized(String text) {
        DeliveryStatusMap.Mapped mapped = DeliveryStatusMap.map(text);

        assertThat(mapped).isEqualTo(new DeliveryStatusMap.Mapped(PositionStatus.PLANNED, true));
        assertThat(DeliveryStatusMap.isBlank(text)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"W drodze", "Delivered", "хз"})
    void unknownStatusIsPlannedAndNotRecognized(String text) {
        DeliveryStatusMap.Mapped mapped = DeliveryStatusMap.map(text);

        assertThat(mapped.status()).isEqualTo(PositionStatus.PLANNED);
        assertThat(mapped.recognized()).isFalse();
        assertThat(DeliveryStatusMap.isBlank(text)).isFalse();
    }

    @Test
    void orderNameAndNumberAreOneOrder() {
        assertThat(DeliveriesSectionWriter.orderKey("Zamówienie 3")).isEqualTo("n:3");
        assertThat(DeliveriesSectionWriter.orderKey("3")).isEqualTo("n:3");
        assertThat(DeliveriesSectionWriter.orderKey("Zamówienie 10")).isEqualTo("n:10");
        assertThat(DeliveriesSectionWriter.orderKey("Zamówienie 3")).isNotEqualTo(
                DeliveriesSectionWriter.orderKey("Zamówienie 30"));
        assertThat(DeliveriesSectionWriter.orderKey("Dostawa  Specjalna")).isEqualTo("t:dostawa specjalna");
        assertThat(DeliveriesSectionWriter.orderKey("  ")).isNull();
        assertThat(DeliveriesSectionWriter.orderKey(null)).isNull();
    }

    @Test
    void quantityNoteNamesTheUnit() {
        assertThat(DeliveriesSectionWriter.unitCode("m2 +zapas")).isEqualTo("m2");
        assertThat(DeliveriesSectionWriter.unitCode("м2 +запас")).isEqualTo("m2");
        assertThat(DeliveriesSectionWriter.unitCode("m² + zapas")).isEqualTo("m2");
        assertThat(DeliveriesSectionWriter.unitCode("m.p +zapas")).isEqualTo("mb");
        assertThat(DeliveriesSectionWriter.unitCode("szt+ 1 rozeta")).isEqualTo("szt");
        assertThat(DeliveriesSectionWriter.unitCode("opakowan")).isEqualTo("szt");
        assertThat(DeliveriesSectionWriter.unitCode(null)).isEqualTo("szt");
    }

    @Test
    void pricesTakeTheNetColumnThenTheGrossTakenBackToNet() {
        assertThat(DeliveriesSectionWriter.purchaseNet(row(null, "100", null))).isEqualByComparingTo("81.30");
        assertThat(DeliveriesSectionWriter.purchaseNet(row("50.504", "100", null))).isEqualByComparingTo("50.50");
        assertThat(DeliveriesSectionWriter.purchaseNet(row("0", "0", null))).isNull();
        assertThat(DeliveriesSectionWriter.purchaseNet(row(null, null, null))).isNull();
        assertThat(DeliveriesSectionWriter.saleNet(row(null, null, "108"))).isEqualByComparingTo("100.00");
        assertThat(DeliveriesSectionWriter.saleNet(row(null, null, "-5"))).isNull();
    }

    @Test
    void expectedDateIsTheDeliveryDateElseTheOrderDate() {
        assertThat(DeliveriesSectionWriter.expectedDate(dates("2026-10-05", "2026-10-01")))
                .isEqualTo(LocalDate.of(2026, 10, 5));
        assertThat(DeliveriesSectionWriter.expectedDate(dates(null, "2026-10-01")))
                .isEqualTo(LocalDate.of(2026, 10, 1));
        assertThat(DeliveriesSectionWriter.expectedDate(dates("5.10.2026", null)))
                .isEqualTo(LocalDate.of(2026, 10, 5));
        assertThat(DeliveriesSectionWriter.expectedDate(dates("jutro", "bez daty"))).isNull();
    }

    private static DeliveryRow row(String net, String gross23, String gross8) {
        return new DeliveryRow(null, null, null, null, null, null, "p", null, null, null, null, null,
                dec(gross23), dec(net), dec(gross8), null, null, null, null, null, 1);
    }

    private static DeliveryRow dates(String deliveryTerm, String orderDate) {
        return new DeliveryRow(null, orderDate, deliveryTerm, null, null, null, "p", null, null, null, null, null,
                null, null, null, null, null, null, null, null, 1);
    }

    private static BigDecimal dec(String v) {
        return v == null ? null : new BigDecimal(v);
    }
}
