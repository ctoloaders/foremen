package com.foremen.service.client;

/**
 * FOR-05-14 (R2.7): published when a client profile is saved. {@code savedByClient} is {@code true}
 * when the client saved their own data, {@code false} when staff saved it on the client's behalf.
 * Consumed after commit by {@link ClientDataNotificationEmitter}.
 *
 * @param clientUserId  the client user the profile belongs to
 * @param savedByClient whether the client themselves saved it
 */
public record ClientDataSavedEvent(Long clientUserId, boolean savedByClient) {
}
