package com.foremen.controller.model;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * FOR-05-16 (R1, R2): the package works table read model.
 *
 * @param packages active packages in column order, with overrides, effective values and saved prices
 * @param groups   active works grouped by work category (category order, then work code)
 * @param defaults the global defaults
 */
public record PackageWorksResponse(
        List<PackageColumn> packages,
        List<Group> groups,
        Defaults defaults) {

    /**
     * @param constructionPercent          the package override, null = global default
     * @param designPricePerM2             the package override, null = global default
     * @param effectiveConstructionPercent override or default
     * @param effectiveDesignPricePerM2    override or default
     * @param prices                       subtotals of the saved state for the reference area
     */
    public record PackageColumn(
            Long id,
            String code,
            String name,
            BigDecimal constructionPercent,
            BigDecimal designPricePerM2,
            BigDecimal effectiveConstructionPercent,
            BigDecimal effectiveDesignPricePerM2,
            Prices prices) {
    }

    public record Prices(
            BigDecimal worksNet,
            BigDecimal worksPerM2,
            BigDecimal constructionM2,
            BigDecimal designM2,
            BigDecimal finishingM2,
            BigDecimal pricePerM2) {
    }

    public record Group(Long workCategoryId, String name, List<Work> works) {
    }

    /**
     * @param volumes packageId to volume; the key is present only when the work is in the package
     */
    public record Work(
            Long workItemId,
            String code,
            String name,
            String unit,
            BigDecimal catalogPriceNet,
            Map<Long, BigDecimal> volumes) {
    }

    public record Defaults(BigDecimal constructionPercent, BigDecimal designPricePerM2) {
    }
}
