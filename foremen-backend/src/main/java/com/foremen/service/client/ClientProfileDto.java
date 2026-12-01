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
        String phone,
        String documentEmail) {
}
