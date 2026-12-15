package com.foremen.service.gdriveimport.validate;

import static com.foremen.service.gdriveimport.validate.ValidatorsTest.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.foremen.service.gdriveimport.parse.ParseModel.*;

/**
 * FOR-05-04c task 20.2 - the eight banded validators with a difference in each band: within the base
 * tolerance (PASS), above it and within the minor band (WARN / minorDeviation), above the minor band (FAIL).
 *
 * <p><b>Validates: Requirements 23.2, 23.3</b>
 *
 * <p>Repeatability: pure in-memory fixtures, no setup or teardown.
 */
class ValidatorBandsTest {

    /** Money: base 1.00, minor 10.00. Quantity: base 0.01, minor 0.10. */
    static final Tolerances BANDS = new Tolerances(d("1.00"), d("0.01"), d("10.00"), d("0.10"));

    static final BigDecimal[] MONEY = {d("0.50"), d("5.00"), d("20.00")};
    static final BigDecimal[] QUANTITY = {d("0.01"), d("0.05"), d("0.50")};

    private static ValidationContext banded(ValidationContext c) {
        return new ValidationContext(c.results(), BANDS);
    }

    private static Arguments money(String name, Function<BigDecimal, ValidationResult> run) {
        return Arguments.of(name, run, MONEY);
    }

    static Stream<Arguments> validators() {
        return Stream.of(
                money("ofertaVsSumaTotal", delta -> new OfertaVsSumaTotal().validate(banded(ctx(
                        oferta("1000", List.of(), line("1", 1, "a", d("1000").subtract(delta).toPlainString(), null)),
                        suma("1000"))))),
                money("ofertaVsSumaCategories", delta -> new OfertaVsSumaCategories().validate(banded(ctx(
                        oferta(null, List.of(), line("1", 1, "a", d("100").add(delta).toPlainString(), null)),
                        suma("100", sumaCat(1, "100")))))),
                Arguments.of("wymiaryFloorSum", (Function<BigDecimal, ValidationResult>) delta ->
                        new WymiaryFloorSum().validate(banded(ctx(new WymiaryData(
                                List.of(new Room("a", null, "B", 1, metrics("10.50")),
                                        new Room("b", null, "C", 1, metrics("5.25"))),
                                metrics(d("15.75").add(delta).toPlainString()), null, null)))), QUANTITY),
                money("workerSheetTotals", delta -> new WorkerSheetTotals().validate(banded(ctx(
                        new WorkersData(List.of(new Worker("A", "A", d("1000").add(delta), List.of(
                                new WorkerLine("Плитка", "m2", d("50"), d("20"), d("1000"), 3))),
                                new Worker("B", "B", d("100"), List.of(
                                        new WorkerLine("Работа", "h", d("10"), d("10"), null, 3)))),
                                List.of()))))),
                money("harmonogramVsSuma", delta -> new HarmonogramVsSuma().validate(banded(ctx(
                        new HarmonogramPracData(null, null, null, null, List.of(
                                new ScheduleCategory(1, "c", d("100").add(delta), null, null, null, null, null,
                                        null, null)), null),
                        suma("100", sumaCat(1, "100")))))),
                money("annexSums", delta -> new AnnexSums().validate(banded(ctx(new DodatkoweData(List.of(
                        new Annex(1, null, true, d("100").add(delta), List.of(
                                new AnnexLine("1", "a", null, null, null, null, d("100"), null, 5))))))))),
                money("rozliczenieTotals", delta -> new RozliczenieTotals().validate(banded(ctx(
                        new RozliczenieData(new RozliczenieSummary(null, null, null, null,
                                d("100").add(delta), null, null), List.of(payment("100"))))))),
                money("materialsTotal", delta -> new MaterialsTotal().validate(banded(ctx(new MaterialsData(List.of(
                        new MaterialsSheet("CONSTRUCTION", "Mat. budowlane", d("100").add(delta), null, List.of(
                                new MaterialRow(null, null, null, d("40"), null, null, null, null, null, null, 7),
                                new MaterialRow(null, null, null, d("60"), null, null, null, null, null, null,
                                        8))))))))));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("validators")
    void differenceInEachBand(String name, Function<BigDecimal, ValidationResult> run, BigDecimal[] deltas) {
        ValidationResult withinTolerance = run.apply(deltas[0]);
        assertThat(withinTolerance.status()).as(name + " base").isEqualTo(ValidationStatus.PASS);
        assertThat(withinTolerance.minorDeviation()).isFalse();

        ValidationResult minor = run.apply(deltas[1]);
        assertThat(minor.status()).as(name + " minor").isEqualTo(ValidationStatus.WARN);
        assertThat(minor.messageCode()).isEqualTo(ValidationResult.MINOR_DEVIATION);
        assertThat(minor.minorDeviation()).isTrue();
        assertThat(minor.failed()).isFalse();
        assertThat(minor.mismatches()).isNotEmpty();

        ValidationResult major = run.apply(deltas[2]);
        assertThat(major.status()).as(name + " major").isEqualTo(ValidationStatus.FAIL);
        assertThat(major.minorDeviation()).isFalse();
        assertThat(major.failed()).isTrue();
    }

    @org.junit.jupiter.api.Test
    void edgesBelongToTheLowerBand() {
        // exactly the base tolerance passes, exactly the minor band is still minor
        ValidationContext atBase = banded(ctx(new RozliczenieData(
                new RozliczenieSummary(null, null, null, null, d("101.00"), null, null), List.of(payment("100")))));
        assertThat(new RozliczenieTotals().validate(atBase).status()).isEqualTo(ValidationStatus.PASS);
        ValidationContext atMinor = banded(ctx(new RozliczenieData(
                new RozliczenieSummary(null, null, null, null, d("110.00"), null, null), List.of(payment("100")))));
        assertThat(new RozliczenieTotals().validate(atMinor).minorDeviation()).isTrue();
    }

    @org.junit.jupiter.api.Test
    void workerQtyVsProgressIsUntouchedByTheBands() {
        Worker w = new Worker("A", "A", null, List.of(new WorkerLine("Плитка", "m2", null, d("12"), null, 3)));
        ValidationResult r = new WorkerQtyVsProgress().validate(banded(ctx(new WorkersData(List.of(w), List.of()),
                oferta(null, List.of(), line("1", 1, "плитка", "0", "10")))));
        assertThat(r.status()).isEqualTo(ValidationStatus.WARN);
        assertThat(r.minorDeviation()).isFalse();
    }
}
