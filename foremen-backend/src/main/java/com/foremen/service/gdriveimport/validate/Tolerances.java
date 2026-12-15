package com.foremen.service.gdriveimport.validate;

import com.foremen.config.gdrive.GdriveImportProperties;

import java.math.BigDecimal;

/**
 * FOR-05-04b - tolerances of the validators. A difference equal to the tolerance still passes.
 * FOR-05-04c (Requirement 23.1) adds the minor bands: a difference above the base tolerance and not
 * above the minor band of its unit is a minor deviation.
 *
 * @param money         absolute tolerance of money sums
 * @param quantity      absolute tolerance of quantities and areas
 * @param moneyMinor    upper limit of a minor money deviation (not below {@code money})
 * @param quantityMinor upper limit of a minor quantity or area deviation (not below {@code quantity})
 */
public record Tolerances(BigDecimal money, BigDecimal quantity, BigDecimal moneyMinor, BigDecimal quantityMinor) {

    /** Unit of a compared figure; selects the base tolerance and the minor band. */
    public enum Unit { MONEY, QUANTITY }

    /** Classification of a difference against the base tolerance and the minor band. */
    public enum Band { PASS, MINOR, MAJOR }

    public Tolerances {
        if (money == null || money.signum() < 0 || quantity == null || quantity.signum() < 0) {
            throw new IllegalArgumentException("Tolerances must be non-negative");
        }
        if (moneyMinor == null || moneyMinor.compareTo(money) < 0
                || quantityMinor == null || quantityMinor.compareTo(quantity) < 0) {
            throw new IllegalArgumentException("A minor band must not be below its base tolerance");
        }
    }

    /** Keeps the FOR-05-04b behaviour: the minor band equals the base tolerance. */
    public Tolerances(BigDecimal money, BigDecimal quantity) {
        this(money, quantity, money, quantity);
    }

    public static Tolerances from(GdriveImportProperties properties) {
        return new Tolerances(properties.toleranceMoney(), properties.toleranceQuantity(),
                properties.toleranceMoneyMinor(), properties.toleranceQuantityMinor());
    }

    public static Tolerances defaults() {
        return new Tolerances(new BigDecimal("1.00"), new BigDecimal("0.01"));
    }

    public boolean moneyEqual(BigDecimal a, BigDecimal b) {
        return a.subtract(b).abs().compareTo(money) <= 0;
    }

    public boolean quantityEqual(BigDecimal a, BigDecimal b) {
        return a.subtract(b).abs().compareTo(quantity) <= 0;
    }

    /**
     * Classifies an absolute difference: {@code PASS} up to the base tolerance, {@code MINOR} up to the minor
     * band, {@code MAJOR} above it.
     */
    public Band band(BigDecimal difference, Unit unit) {
        BigDecimal d = difference.abs();
        BigDecimal base = unit == Unit.MONEY ? money : quantity;
        BigDecimal minor = unit == Unit.MONEY ? moneyMinor : quantityMinor;
        if (d.compareTo(base) <= 0) {
            return Band.PASS;
        }
        return d.compareTo(minor) <= 0 ? Band.MINOR : Band.MAJOR;
    }
}
