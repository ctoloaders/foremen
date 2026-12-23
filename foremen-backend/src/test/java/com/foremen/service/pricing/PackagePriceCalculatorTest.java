package com.foremen.service.pricing;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.foremen.service.pricing.PackagePriceCalculator.Result;
import com.foremen.service.pricing.PackagePriceCalculator.WorkLine;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * FOR-05-16 task 2.1: {@link PackagePriceCalculator} against the shared vectors
 * ({@code package-works/price-vectors.json}) plus a property on empty-cell exclusion.
 *
 * <p><b>Validates: Requirements 2.1, 2.2, 2.3</b>
 */
class PackagePriceCalculatorTest {

    private final PackagePriceCalculator calculator = new PackagePriceCalculator();

    static Stream<JsonNode> vectors() throws Exception {
        try (InputStream in = PackagePriceCalculatorTest.class.getResourceAsStream("/package-works/price-vectors.json")) {
            JsonNode root = new ObjectMapper().readTree(in);
            List<JsonNode> list = new ArrayList<>();
            root.get("vectors").forEach(list::add);
            return list.stream();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("vectors")
    void matchesSharedVector(JsonNode v) {
        List<WorkLine> works = new ArrayList<>();
        v.get("works").forEach(w -> works.add(new WorkLine(dec(w.get("volume")), dec(w.get("price")))));

        Result r = calculator.compute(works, dec(v.get("constructionPercent")),
                dec(v.get("designPricePerM2")), dec(v.get("finishingPerM2")));

        JsonNode e = v.get("expected");
        assertThat(r.worksNet()).isEqualByComparingTo(dec(e.get("worksNet")));
        assertThat(r.worksPerM2()).isEqualByComparingTo(dec(e.get("worksPerM2")));
        assertThat(r.constructionM2()).isEqualByComparingTo(dec(e.get("constructionM2")));
        assertThat(r.designM2()).isEqualByComparingTo(dec(e.get("designM2")));
        assertThat(r.finishingM2()).isEqualByComparingTo(dec(e.get("finishingM2")));
        assertThat(r.pricePerM2()).isEqualByComparingTo(dec(e.get("pricePerM2")));
    }

    @Test
    void nullInputsAreTreatedAsZero() {
        Result r = calculator.compute(null, null, null, null);
        assertThat(r.pricePerM2()).isEqualByComparingTo("0");
    }

    @Test
    void nonPositiveAreaIsRejected() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> calculator.compute(List.of(), BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN, BigDecimal.ZERO));
    }

    @Test
    void nullCatalogPriceCountsAsZeroAndNullLineIsSkipped() {
        List<WorkLine> works = new ArrayList<>();
        works.add(new WorkLine(new BigDecimal("5"), null));
        works.add(null);
        works.add(new WorkLine(new BigDecimal("2"), new BigDecimal("10")));

        Result r = calculator.compute(works, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);

        assertThat(r.worksNet()).isEqualByComparingTo("20.00");
        assertThat(r.pricePerM2()).isEqualByComparingTo("0.40");
    }

    @Test
    void customAreaDividesWorks() {
        Result r = calculator.compute(List.of(new WorkLine(new BigDecimal("10"), new BigDecimal("10"))),
                new BigDecimal("50"), new BigDecimal("1"), new BigDecimal("2"), new BigDecimal("10"));

        // 100 / 10 = 10; +50% = 5; +1 +2 = 18
        assertThat(r.worksPerM2()).isEqualByComparingTo("10.0000");
        assertThat(r.constructionM2()).isEqualByComparingTo("5.0000");
        assertThat(r.pricePerM2()).isEqualByComparingTo("18.00");
    }

    @Test
    void negativeAreaIsRejected() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> calculator.compute(List.of(), BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN, new BigDecimal("-1")));
    }

    @Test
    void reportedFiguresAreRoundedHalfUpWithoutAffectingPrice() {
        // 0.005 net -> worksNet 0.01 (HALF_UP); worksPerM2 = 0.0001
        Result r = calculator.compute(List.of(new WorkLine(new BigDecimal("0.005"), BigDecimal.ONE)),
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
        assertThat(r.worksNet()).isEqualTo(new BigDecimal("0.01"));
        assertThat(r.worksPerM2()).isEqualTo(new BigDecimal("0.0001"));
        assertThat(r.pricePerM2()).isEqualTo(new BigDecimal("0.00"));
    }

    /** Adding works with an empty cell never changes any figure (R2.1). */
    @Property(tries = 100)
    void emptyCellsDoNotChangeResult(@ForAll("lines") List<WorkLine> filled, @ForAll("prices") List<BigDecimal> emptyPrices) {
        List<WorkLine> withEmpty = new ArrayList<>(filled);
        emptyPrices.forEach(p -> withEmpty.add(new WorkLine(null, p)));

        Result a = calculator.compute(filled, new BigDecimal("20"), new BigDecimal("50"), new BigDecimal("100"));
        Result b = calculator.compute(withEmpty, new BigDecimal("20"), new BigDecimal("50"), new BigDecimal("100"));

        assertThat(b).isEqualTo(a);
    }

    @Provide
    Arbitrary<List<WorkLine>> lines() {
        Arbitrary<BigDecimal> vol = Arbitraries.bigDecimals().between(BigDecimal.ZERO, new BigDecimal("1000")).ofScale(3);
        Arbitrary<BigDecimal> price = Arbitraries.bigDecimals().between(BigDecimal.ZERO, new BigDecimal("500")).ofScale(2);
        return net.jqwik.api.Combinators.combine(vol, price).as(WorkLine::new).list().ofMaxSize(15);
    }

    @Provide
    Arbitrary<List<BigDecimal>> prices() {
        return Arbitraries.bigDecimals().between(BigDecimal.ZERO, new BigDecimal("500")).ofScale(2).list().ofMaxSize(10);
    }

    private static BigDecimal dec(JsonNode n) {
        return n == null || n.isNull() ? null : new BigDecimal(n.asText());
    }
}
