package com.foremen.controller.model;

import java.math.BigDecimal;

import jakarta.validation.constraints.NotNull;

/**
 * Links a purchase line to a work category, and optionally to one work of that category.
 *
 * @param workCategoryId     the estimate work category
 * @param workItemId         the estimate work, or null for the category alone
 * @param receiptVatPercent  VAT percent on the receipt, or null
 * @param clientSaleGross    gross price charged to the client, or null
 */
public record WorkLinkRequestModel(@NotNull Long workCategoryId, Long workItemId,
                                   BigDecimal receiptVatPercent, BigDecimal clientSaleGross) {
}
