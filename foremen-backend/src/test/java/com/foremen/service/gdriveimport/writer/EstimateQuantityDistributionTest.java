package com.foremen.service.gdriveimport.writer;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import com.foremen.service.gdriveimport.parse.ParseModel.OfertaLine;
import com.foremen.service.gdriveimport.writer.EstimateSectionWriter.CellQty;
import com.foremen.service.gdriveimport.writer.EstimateSectionWriter.Distribution;
import com.foremen.service.gdriveimport.writer.EstimateSectionWriter.RoomRef;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * FOR-05-04b task 4.3 - how a row's quantity is placed into rooms: the sheet's per-room quantities,
 * the floor-area split for area units, and the first-room fallback.
 *
 * <p>Validates: Requirements 6.2
 */
class EstimateQuantityDistributionTest {

    private static final BigDecimal TOL = new BigDecimal("0.01");
    private static final RoomRef SALON = new RoomRef(1L, "salon", new BigDecimal("20.00"));
    private static final RoomRef BEDROOM = new RoomRef(2L, "Sypialnia", new BigDecimal("12.00"));
    private static final RoomRef BATH = new RoomRef(3L, "laz1", new BigDecimal("8.00"));
    private static final List<RoomRef> ROOMS = List.of(SALON, BEDROOM, BATH);

    private static OfertaLine line(String unit, String qty, Map<String, BigDecimal> roomQty) {
        return new OfertaLine("1.01", 1, "Praca", "Работа", unit, new BigDecimal(qty), BigDecimal.ONE, null, null,
                null, null, null, null, null, null, null, null, null, roomQty, 5);
    }

    private static BigDecimal sum(Distribution d) {
        return d.cells().stream().map(CellQty::quantity).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Test
    void sheetQuantitiesAreKeptPerRoomMatchedByNormalizedName() {
        Distribution d = EstimateSectionWriter.distribute(line("m2", "30.00",
                Map.of("SALON", new BigDecimal("20.00"), "sypialnia", new BigDecimal("10.00"))), ROOMS, true, TOL);
        assertThat(d.cells()).extracting(c -> c.room().id()).containsExactly(1L, 2L);
        assertThat(d.cells()).extracting(CellQty::quantity)
                .usingComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                .containsExactly(new BigDecimal("20.00"), new BigDecimal("10.00"));
        assertThat(d.proportional() || d.toFirstRoom() || d.remainderToFirst()).isFalse();
    }

    @Test
    void aPartOfTheTotalWithoutARoomColumnGoesToTheFirstCell() {
        Distribution d = EstimateSectionWriter.distribute(line("kpl", "5",
                Map.of("laz1", new BigDecimal("2"), "ghost", new BigDecimal("3"))), ROOMS, false, TOL);
        assertThat(d.cells()).hasSize(1);
        assertThat(d.cells().get(0).quantity()).isEqualByComparingTo("5");
        assertThat(d.remainderToFirst()).isTrue();
    }

    @Test
    void anAreaRowWithoutRoomQuantitiesIsSplitByFloorArea() {
        Distribution d = EstimateSectionWriter.distribute(line("m²", "40.00", Map.of()), ROOMS, true, TOL);
        assertThat(d.proportional()).isTrue();
        assertThat(d.cells()).extracting(CellQty::quantity).usingComparatorForType(BigDecimal::compareTo,
                BigDecimal.class).containsExactly(new BigDecimal("20.00"), new BigDecimal("12.00"),
                        new BigDecimal("8.00"));
    }

    @Test
    void aNonAreaRowWithoutRoomQuantitiesGoesToTheFirstRoom() {
        Distribution d = EstimateSectionWriter.distribute(line("kpl", "3", Map.of()), ROOMS, false, TOL);
        assertThat(d.toFirstRoom()).isTrue();
        assertThat(d.cells()).hasSize(1);
        assertThat(d.cells().get(0).room()).isEqualTo(SALON);
        assertThat(d.cells().get(0).quantity()).isEqualByComparingTo("3");
    }

    @Test
    void anAreaRowWithoutAnyFloorAreaFallsBackToTheFirstRoom() {
        List<RoomRef> bare = List.of(new RoomRef(1L, "a", null), new RoomRef(2L, "b", BigDecimal.ZERO));
        Distribution d = EstimateSectionWriter.distribute(line("m2", "7", Map.of()), bare, true, TOL);
        assertThat(d.toFirstRoom()).isTrue();
        assertThat(d.cells().get(0).room().id()).isEqualTo(1L);
    }

    @Test
    void areaUnitsAreRecognised() {
        assertThat(EstimateSectionWriter.isAreaUnit("m2")).isTrue();
        assertThat(EstimateSectionWriter.isAreaUnit("M²")).isTrue();
        assertThat(EstimateSectionWriter.isAreaUnit("м2")).isTrue();
        assertThat(EstimateSectionWriter.isAreaUnit("mb")).isFalse();
        assertThat(EstimateSectionWriter.isAreaUnit("kpl")).isFalse();
        assertThat(EstimateSectionWriter.isAreaUnit(null)).isFalse();
    }

    @Provide
    Arbitrary<List<BigDecimal>> weights() {
        return Arbitraries.bigDecimals().between(new BigDecimal("0.50"), new BigDecimal("80.00")).ofScale(2)
                .list().ofMinSize(1).ofMaxSize(13);
    }

    @Provide
    Arbitrary<BigDecimal> quantities() {
        return Arbitraries.bigDecimals().between(new BigDecimal("0.01"), new BigDecimal("500.00")).ofScale(2);
    }

    /** Validates: Requirements 6.2 - the room split always adds up to the line quantity. */
    @Property
    void splitSumsToTheQuantity(@ForAll("quantities") BigDecimal quantity, @ForAll("weights") List<BigDecimal> w) {
        List<BigDecimal> shares = EstimateSectionWriter.split(quantity, w);
        assertThat(shares).hasSize(w.size());
        assertThat(shares.stream().reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo(quantity);
        assertThat(shares).allSatisfy(s -> assertThat(s.signum()).isGreaterThanOrEqualTo(0));
    }

    /** Validates: Requirements 6.2 - a proportional distribution keeps the whole quantity. */
    @Property
    void proportionalDistributionKeepsTheTotal(@ForAll("quantities") BigDecimal quantity,
                                               @ForAll("weights") List<BigDecimal> areas) {
        List<RoomRef> rooms = IntStream.range(0, areas.size())
                .mapToObj(i -> new RoomRef((long) i + 1, "r" + i, areas.get(i))).toList();
        Distribution d = EstimateSectionWriter.distribute(line("m2", quantity.toPlainString(), Map.of()), rooms,
                true, TOL);
        assertThat(sum(d)).isEqualByComparingTo(quantity);
    }
}
