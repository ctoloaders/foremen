package com.foremen.service.estimate.matrix;

import java.math.BigDecimal;

/**
 * The package state and split totals of the Estimate tab header (FOR-05-04 additional tasks).
 * {@code applied == false} means the price-list calculation only; the amounts are then {@code null}.
 * With a package the net total is {@code packageSubtotal + extrasSubtotal} where
 * {@code packageSubtotal = zlM2 x areaM2}. Mirrored by the frontend {@code EstimatePackageSummary}.
 *
 * @param applied         the project's {@code packageApplied} flag
 * @param offerPackageId  the applied offer package id, or {@code null}
 * @param packageCode     the applied offer package code, or {@code null}
 * @param zlM2            the package price per m2 (net)
 * @param areaM2          the apartment area (sum of room floor areas)
 * @param packageSubtotal {@code zlM2 x areaM2}
 * @param extrasSubtotal  the net of works beyond the package at the price list
 * @param total           {@code packageSubtotal + extrasSubtotal}
 * @param packagePrice          FOR-05-16: the package price ({@code zlM2 x areaM2}), the first of the two prices
 * @param overPackagePrice      FOR-05-16: the over-package price range: over-package works + their construction
 *                              materials from the norms + the additional finishing materials
 * @param packageWorksValue     FOR-05-16: quantity x catalog price of the package works
 * @param packageConsumption    FOR-05-16: the amount of the "Package consumption" row
 * @param packageFinishingQty   FOR-05-16: the quantity of finishing materials with the package mark
 * @param overPackageWorks      FOR-05-16: the net of the over-package works
 * @param overPackageConstruction FOR-05-16: the estimated over-package construction materials cost (range)
 * @param overPackageFinishing  FOR-05-16: the estimated additional finishing materials cost (range)
 */
public record EstimatePackageSummaryDto(
        boolean applied,
        Long offerPackageId,
        String packageCode,
        BigDecimal zlM2,
        BigDecimal areaM2,
        BigDecimal packageSubtotal,
        BigDecimal extrasSubtotal,
        BigDecimal total,
        BigDecimal packagePrice,
        MoneyRange overPackagePrice,
        BigDecimal packageWorksValue,
        BigDecimal packageConsumption,
        BigDecimal packageFinishingQty,
        BigDecimal overPackageWorks,
        MoneyRange overPackageConstruction,
        MoneyRange overPackageFinishing) {

    /** The FOR-05-04 shape: the package split without the FOR-05-16 figures (they stay {@code null}). */
    public EstimatePackageSummaryDto(
            boolean applied, Long offerPackageId, String packageCode, BigDecimal zlM2, BigDecimal areaM2,
            BigDecimal packageSubtotal, BigDecimal extrasSubtotal, BigDecimal total) {
        this(applied, offerPackageId, packageCode, zlM2, areaM2, packageSubtotal, extrasSubtotal, total,
                packageSubtotal, null, null, null, null, null, null, null);
    }

    /** The "no package applied" summary. */
    public static final EstimatePackageSummaryDto NONE =
            new EstimatePackageSummaryDto(false, null, null, null, null, null, null, null);
}
