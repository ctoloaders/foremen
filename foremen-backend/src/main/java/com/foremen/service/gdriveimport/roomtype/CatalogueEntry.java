package com.foremen.service.gdriveimport.roomtype;

/** One active entry of the room-type catalogue, as sent to the detector and used by the matcher. */
public record CatalogueEntry(Long id, String code, String nameRu, String namePl) {}
