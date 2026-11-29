package com.foremen.controller;

/** Confirms an offer from the payment schedule and uses its gross total as the schedule basis. */
public record AcceptOfferRequest(Long projectId, Long offerId) {
}
