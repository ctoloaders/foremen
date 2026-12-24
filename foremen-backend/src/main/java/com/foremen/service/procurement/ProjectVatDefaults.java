package com.foremen.service.procurement;

import java.math.BigDecimal;

import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.VatRateEntity;

/**
 * FOR-11-00 bug-report Round 2 #1: the sale VAT a purchase position takes by default is the VAT of its project
 * ({@code projects.vat_rate_id}); a position may override it ({@code purchase_positions.sale_vat_rate_id}). A
 * project without a VAT falls back to the dictionary 8 % rate. The purchase VAT stays 23 % ({@link ShopPriceMath}).
 */
public final class ProjectVatDefaults {

    /** Dictionary fallback when the project has no VAT. */
    public static final BigDecimal FALLBACK_SALE_VAT_PERCENT = new BigDecimal("8");

    private ProjectVatDefaults() {
    }

    /** Sale VAT percentage of the project; 8 when the project has none. */
    public static BigDecimal saleVat(ProjectEntity project) {
        VatRateEntity rate = project == null ? null : project.getVatRate();
        return rate != null && rate.getRate() != null ? rate.getRate() : FALLBACK_SALE_VAT_PERCENT;
    }

    /**
     * The VAT dictionary entry to store as the default {@code saleVatRate} of a position of the project: the
     * project's own rate, else the active (then any) dictionary rate of 8 %, else {@code null}.
     */
    public static VatRateEntity saleVatRate(ProjectEntity project, Iterable<VatRateEntity> dictionary) {
        if (project != null && project.getVatRate() != null) {
            return project.getVatRate();
        }
        return find(dictionary, FALLBACK_SALE_VAT_PERCENT);
    }

    /** The active dictionary entry of the rate, else an inactive one, else {@code null}. */
    public static VatRateEntity find(Iterable<VatRateEntity> dictionary, BigDecimal percent) {
        if (dictionary == null) {
            return null;
        }
        VatRateEntity inactive = null;
        for (VatRateEntity r : dictionary) {
            if (r.getRate() != null && r.getRate().compareTo(percent) == 0) {
                if (r.isActive()) {
                    return r;
                }
                inactive = r;
            }
        }
        return inactive;
    }
}
