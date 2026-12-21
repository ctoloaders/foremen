package com.foremen.service.procurement.packagefunding;

import java.math.BigDecimal;

/**
 * FOR-11-08 (R3.5): the funding budget of a package project, all gross (PLN).
 *
 * @param paidWorks              Σ paid gross of the project's WORKS payments
 * @param approvedWorksRevenue   confirmed value of the approved work reports, converted to gross
 * @param unallocated            {@code max(0, paidWorks - approvedWorksRevenue)}
 * @param cap                    {@code 0.5 × unallocated}
 * @param funded                 Σ of the active fundings of the project
 * @param remaining              {@code cap - funded}
 * @param positionAmount         gross funding amount of the requested position, {@code null} when none is asked
 */
public record PackageFundingBudget(
        BigDecimal paidWorks,
        BigDecimal approvedWorksRevenue,
        BigDecimal unallocated,
        BigDecimal cap,
        BigDecimal funded,
        BigDecimal remaining,
        BigDecimal positionAmount) {

    /** The same figures with the funding amount of one position. */
    public PackageFundingBudget withPositionAmount(BigDecimal amount) {
        return new PackageFundingBudget(paidWorks, approvedWorksRevenue, unallocated, cap, funded, remaining, amount);
    }
}
