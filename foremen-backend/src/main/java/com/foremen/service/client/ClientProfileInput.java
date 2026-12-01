package com.foremen.service.client;

import com.foremen.dao.model.ClientType;

/** Write model of a client profile (FOR-05-14, R2.2). A null {@code clientType} means PERSON. */
public record ClientProfileInput(
        ClientType clientType,
        String name,
        String nip,
        String address,
        String phone,
        String documentEmail) {
}
