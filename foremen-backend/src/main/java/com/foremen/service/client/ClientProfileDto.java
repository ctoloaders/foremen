package com.foremen.service.client;

import com.foremen.dao.model.ClientType;

/** Read model of a client profile (FOR-05-14, R2.2). */
public record ClientProfileDto(
        Long id,
        Long userId,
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
