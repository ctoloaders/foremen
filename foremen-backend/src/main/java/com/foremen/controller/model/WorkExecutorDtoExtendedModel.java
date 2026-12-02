package com.foremen.controller.model;

import java.util.List;

public record WorkExecutorDtoExtendedModel(Long id, String legalName, String displayName, String nip, String address,
    String googlePlaceId, String formattedAddress, java.math.BigDecimal latitude, java.math.BigDecimal longitude, String regon, String email,
    String representativeName, String representativeRole,
                                           List<WorkExecutorBankAccountDto> bankAccounts) {}
