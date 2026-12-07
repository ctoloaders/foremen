package com.foremen.controller.model.client;

/**
 * FOR-11-07b R26.4: a catalog material offered to the client for a slot. {@code money} is the indicative client
 * price at 8 % VAT ({@code null} when the material has no price); no purchase-side value is exposed.
 */
public record ClientCatalogItemDto(Long materialId, String model, String sku, String producerName, String link,
                                   String photo, ClientMoneyDto money) {
}
