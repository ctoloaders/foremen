package com.foremen.service.client;

import com.foremen.dao.model.ClientType;

/** Write model of a client profile (FOR-05-14, R2.2). A null {@code clientType} means PERSON. */
public record ClientProfileInput(
        ClientType clientType,
        String name,
        String nip,
        String address,
        String googlePlaceId,
        String formattedAddress,
        java.math.BigDecimal latitude,
        java.math.BigDecimal longitude,
        String pesel,
        String idDocument,
        String phone,
        String documentEmail) {
}
