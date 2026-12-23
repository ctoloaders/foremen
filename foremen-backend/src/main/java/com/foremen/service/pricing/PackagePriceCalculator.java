package com.foremen.service.pricing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;

import org.springframework.stereotype.Component;

/**
 * FOR-05-16 (R2.1, R2.2, R2.3): the package price per m² for the reference apartment.
 *
 * <pre>
 *   worksNet       = Σ over works WITH a volume: volume × catalogPriceNet   (empty cell = no cost, left out)
 *   worksPerM2     = worksNet / referenceArea
 *   constructionM2 = worksPerM2 × constructionPercent / 100
 *   designM2       = designPricePerM2
 *   pricePerM2     = round2( worksPerM2 + constructionM2 + designM2 + finishingM2 )
 * </pre>
 *
 * <p>Pure and stateless. Intermediate values are kept at scale 10 and only the reported figures are
 * rounded (HALF_UP), so the price is not affected by the rounding of the displayed subtotals. The
 * frontend {@code computePrices} follows the same rules and the same shared vectors
 * ({@code package-works/price-vectors.json}).
 */
@Component
public class PackagePriceCalculator {

    /** The reference apartment area, m². */
    public static final BigDecimal REFERENCE_AREA = BigDecimal.valueOf(50);

    private static final int WORK_SCALE = 10;

    /**
     * One work's cell in a package.
     *
     * @param volume          the volume in the package; {@code null} is an empty cell (excluded)
     * @param catalogPriceNet the work's catalog net price per unit; {@code null} counts as 0
     */
    public record WorkLine(BigDecimal volume, BigDecimal catalogPriceNet) {
    }

    /**
     * Subtotals of one package.
     *
     * @param worksNet       works net total, 2 decimals
     * @param worksPerM2     works per m², 4 decimals
     * @param constructionM2 construction materials per m², 4 decimals
     * @param designM2       design per m², 2 decimals
     * @param finishingM2    finishing materials per m², 2 decimals
     * @param pricePerM2     the package price per m², 2 decimals
     */
    public record Result(BigDecimal worksNet, BigDecimal worksPerM2, BigDecimal constructionM2,
            BigDecimal designM2, BigDecimal finishingM2, BigDecimal pricePerM2) {
    }

    /** Computes the package price with the {@link #REFERENCE_AREA}. */
    public Result compute(Collection<WorkLine> works, BigDecimal constructionPercent,
            BigDecimal designPricePerM2, BigDecimal finishingPerM2) {
        return compute(works, constructionPercent, designPricePerM2, finishingPerM2, REFERENCE_AREA);
    }

    public Result compute(Collection<WorkLine> works, BigDecimal constructionPercent,
            BigDecimal designPricePerM2, BigDecimal finishingPerM2, BigDecimal area) {
        if (area == null || area.signum() <= 0) {
            throw new IllegalArgumentException("area must be positive");
        }
        BigDecimal worksNet = BigDecimal.ZERO;
        if (works != null) {
            for (WorkLine w : works) {
                if (w == null || w.volume() == null) {
                    continue;
                }
                BigDecimal price = w.catalogPriceNet() == null ? BigDecimal.ZERO : w.catalogPriceNet();
                worksNet = worksNet.add(w.volume().multiply(price));
            }
        }
        BigDecimal percent = orZero(constructionPercent);
        BigDecimal design = orZero(designPricePerM2);
        BigDecimal finishing = orZero(finishingPerM2);

        BigDecimal worksPerM2 = worksNet.divide(area, WORK_SCALE, RoundingMode.HALF_UP);
        BigDecimal constructionM2 = worksPerM2.multiply(percent)
                .divide(BigDecimal.valueOf(100), WORK_SCALE, RoundingMode.HALF_UP);
        BigDecimal price = worksPerM2.add(constructionM2).add(design).add(finishing);

        return new Result(
                worksNet.setScale(2, RoundingMode.HALF_UP),
                worksPerM2.setScale(4, RoundingMode.HALF_UP),
                constructionM2.setScale(4, RoundingMode.HALF_UP),
                design.setScale(2, RoundingMode.HALF_UP),
                finishing.setScale(2, RoundingMode.HALF_UP),
                price.setScale(2, RoundingMode.HALF_UP));
    }

    private static BigDecimal orZero(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
