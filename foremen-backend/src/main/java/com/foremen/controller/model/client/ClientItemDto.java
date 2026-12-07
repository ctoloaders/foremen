package com.foremen.controller.model.client;

/** FOR-11-02: material shown to the client. */
public record ClientItemDto(Long materialId, String model, String sku, String producerName,
                            String link, String photo, Long typeId, String typeName) {

    /** Item without a finishing type (options, history). */
    public ClientItemDto(Long materialId, String model, String sku, String producerName, String link, String photo) {
        this(materialId, model, sku, producerName, link, photo, null, null);
    }
}
