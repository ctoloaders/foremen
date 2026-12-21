package com.foremen.service.procurement.packagefunding;

import java.math.BigDecimal;

import com.foremen.dao.model.PositionStatus;

/**
 * FOR-11-08 (R3.4): the response of {@code POST /api/purchase-positions/{id}/fund-from-works}.
 *
 * @param fundingId   id of the stored funding row
 * @param positionId  the funded position
 * @param status      the position status after funding ({@code WITH_BUYER})
 * @param amountGross the funded gross amount
 * @param budget      the project budget after the funding
 */
public record PackageFundingResult(Long fundingId, Long positionId, PositionStatus status, BigDecimal amountGross,
                                   PackageFundingBudget budget) {
}
