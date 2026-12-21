package com.foremen.service.procurement.packagefunding;

/**
 * FOR-11-08 (R7.1): published by {@link PackageFundingService} when a package position is funded from paid
 * works money. Carries the display values so the after-commit emitter needs no database session.
 */
public record PackageFundedEvent(Long positionId, Long projectId, String material, String project) {
}
