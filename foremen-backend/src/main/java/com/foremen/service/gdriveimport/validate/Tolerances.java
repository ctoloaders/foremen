package com.foremen.service.gdriveimport.validate;

import com.foremen.config.gdrive.GdriveImportProperties;

import java.math.BigDecimal;

/**
 * FOR-05-04b - tolerances of the validators. A difference equal to the tolerance still passes.
 *
 * @param money    absolute tolerance of money sums
 * @param quantity absolute tolerance of quantities and areas
 */
public record Tolerances(BigDecimal money, BigDecimal quantity) {

    public Tolerances {
        if (money == null || money.signum() < 0 || quantity == null || quantity.signum() < 0) {
            throw new IllegalArgumentException("Tolerances must be non-negative");
        }
    }

    public static Tolerances from(GdriveImportProperties properties) {
        return new Tolerances(properties.toleranceMoney(), properties.toleranceQuantity());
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
}
