package com.foremen.service.gdriveimport.validate;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import com.foremen.service.gdriveimport.validate.Tolerances.Band;
import com.foremen.service.gdriveimport.validate.Tolerances.Unit;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * FOR-05-04c task 18.5 - Property 9: the banding function partitions the differences and is monotone.
 *
 * <p>Covers {@code Tolerances.band}. The {@code ValidationResult.banded} half of the property is added with
 * that method in task 20.1.
 *
 * <p><b>Validates: Requirements 23.1, 23.4</b>
 */
class TolerancesBandPropertyTest {

    private static BigDecimal cents(long c) {
        return BigDecimal.valueOf(c, 2);
    }

    /** Base tolerance T and minor band M >= T, in cents, for both units. */
    @Provide
    Arbitrary<Tolerances> tolerances() {
        Arbitrary<long[]> pair = Combinators.combine(
                Arbitraries.longs().between(0, 5_000),
                Arbitraries.longs().between(0, 5_000))
                .as((base, extra) -> new long[] {base, base + extra});
        return Combinators.combine(pair, pair)
                .as((m, q) -> new Tolerances(cents(m[0]), cents(q[0]), cents(m[1]), cents(q[1])));
    }

    @Provide
    Arbitrary<BigDecimal> differences() {
        return Arbitraries.longs().between(-20_000, 20_000).map(TolerancesBandPropertyTest::cents);
    }

    @Provide
    Arbitrary<Unit> units() {
        return Arbitraries.of(Unit.values());
    }

    private static BigDecimal base(Tolerances t, Unit u) {
        return u == Unit.MONEY ? t.money() : t.quantity();
    }

    private static BigDecimal minor(Tolerances t, Unit u) {
        return u == Unit.MONEY ? t.moneyMinor() : t.quantityMinor();
    }

    @Property
    void classesPartitionTheDifferences(@ForAll("tolerances") Tolerances t, @ForAll("differences") BigDecimal diff,
            @ForAll("units") Unit unit) {
        BigDecimal d = diff.abs();
        Band expected = d.compareTo(base(t, unit)) <= 0 ? Band.PASS
                : d.compareTo(minor(t, unit)) <= 0 ? Band.MINOR : Band.MAJOR;

        assertThat(t.band(diff, unit)).isEqualTo(expected);
    }

    @Property
    void signOfTheDifferenceDoesNotMatter(@ForAll("tolerances") Tolerances t, @ForAll("differences") BigDecimal diff,
            @ForAll("units") Unit unit) {
        assertThat(t.band(diff.negate(), unit)).isEqualTo(t.band(diff, unit));
    }

    @Property
    void largerDifferenceNeverGetsLowerClass(@ForAll("tolerances") Tolerances t,
            @ForAll("differences") BigDecimal a, @ForAll("differences") BigDecimal b, @ForAll("units") Unit unit) {
        BigDecimal small = a.abs().min(b.abs());
        BigDecimal large = a.abs().max(b.abs());

        assertThat(t.band(large, unit).ordinal()).isGreaterThanOrEqualTo(t.band(small, unit).ordinal());
    }

    @Property
    void boundariesBelongToTheLowerClass(@ForAll("tolerances") Tolerances t, @ForAll("units") Unit unit) {
        BigDecimal cent = cents(1);

        assertThat(t.band(base(t, unit), unit)).isEqualTo(Band.PASS);
        assertThat(t.band(minor(t, unit), unit))
                .isEqualTo(minor(t, unit).compareTo(base(t, unit)) == 0 ? Band.PASS : Band.MINOR);
        assertThat(t.band(minor(t, unit).add(cent), unit)).isEqualTo(Band.MAJOR);
    }
}
