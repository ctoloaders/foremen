package com.foremen.service.signing.merge;

import java.math.BigDecimal;

import com.foremen.dao.model.AmendmentLineEntity;
import com.foremen.dao.model.EstimateAmendmentEntity;

/** Test access to the package-private table helpers of {@link AmendmentTemplateResolver}. */
public final class AmendmentTemplateResolverAccess {

    private AmendmentTemplateResolverAccess() {
    }

    public static String rows(EstimateAmendmentEntity amendment) {
        return rows(amendment, null);
    }

    public static String rows(EstimateAmendmentEntity amendment, String locale) {
        return AmendmentTemplateResolver.rows(AmendmentTemplateResolver.costLines(amendment), locale);
    }

    public static String total(EstimateAmendmentEntity amendment) {
        BigDecimal sum = BigDecimal.ZERO;
        for (AmendmentLineEntity line : AmendmentTemplateResolver.costLines(amendment)) {
            sum = sum.add(AmendmentTemplateResolver.value(line));
        }
        return AmendmentTemplateResolver.money(sum);
    }
}
