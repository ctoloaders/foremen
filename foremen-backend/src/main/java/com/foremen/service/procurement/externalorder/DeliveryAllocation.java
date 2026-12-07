package com.foremen.service.procurement.externalorder;

import com.foremen.exception.ForemenApiException;
import org.springframework.http.HttpStatus;

/** FOR-11-07b (R11.5, R21.5): how the supplier delivery cost is split across the lines of a supply. */
public enum DeliveryAllocation {
    PROPORTIONAL,
    EQUAL;

    public static final String INVALID = "error.externalOrder.deliveryAllocation.invalid";

    /** Blank or {@code null} gives {@code null} (field omitted); an unknown value is a 400. */
    public static DeliveryAllocation parse(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, INVALID);
        }
    }
}
