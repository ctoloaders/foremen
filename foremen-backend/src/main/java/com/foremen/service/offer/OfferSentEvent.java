package com.foremen.service.offer;

/**
 * FOR-05-07 Round 6 (bugs 6, 7): published by {@code OfferService.send} when a DRAFT offer was sent to the
 * client. {@link OfferNotificationEmitter} consumes it after commit and notifies the project's CLIENT
 * members and its MANAGER members. Carries only ids and plain values, never a loaded entity.
 *
 * @param offerId   the sent offer
 * @param projectId the owning project
 * @param offerName the offer name
 */
public record OfferSentEvent(Long offerId, Long projectId, String offerName) {
}
