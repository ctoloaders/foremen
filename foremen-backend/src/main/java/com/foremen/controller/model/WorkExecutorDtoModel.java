package com.foremen.controller.model;

public record WorkExecutorDtoModel(Long id, String legalName, String displayName, String nip, String address,
                                String googlePlaceId, String formattedAddress, java.math.BigDecimal latitude, java.math.BigDecimal longitude, String regon, String email,
    String representativeName, String representativeRole) {}
