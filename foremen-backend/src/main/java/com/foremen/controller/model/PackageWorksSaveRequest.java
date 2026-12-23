package com.foremen.controller.model;

import java.math.BigDecimal;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

/**
 * FOR-05-16 (R1.4, R1.5, R2.5): the staged changes of the package works table, saved in one transaction.
 * Every list is optional. A {@code null} volume deletes the (package, work) row. A package override entry
 * with a {@code null} field clears that override.
 */
public record PackageWorksSaveRequest(
        @Valid List<VolumeChange> volumes,
        @Valid List<PackageOverride> packageOverrides,
        @Valid Defaults defaults) {

    public record VolumeChange(
            @NotNull Long packageId,
            @NotNull Long workItemId,
            @DecimalMin("0") @DecimalMax("99999999999.999") BigDecimal volume) {
    }

    public record PackageOverride(
            @NotNull Long packageId,
            @DecimalMin("0") @DecimalMax("1000") BigDecimal constructionPercent,
            @DecimalMin("0") @DecimalMax("999999999999.99") BigDecimal designPricePerM2) {
    }

    public record Defaults(
            @NotNull @DecimalMin("0") @DecimalMax("1000") BigDecimal constructionPercent,
            @NotNull @DecimalMin("0") @DecimalMax("999999999999.99") BigDecimal designPricePerM2) {
    }
}
