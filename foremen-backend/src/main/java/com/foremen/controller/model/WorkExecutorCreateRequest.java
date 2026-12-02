package com.foremen.controller.model;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

public record WorkExecutorCreateRequest(
    @NotBlank @Size(max = 255) String legalName,
    @NotBlank @Size(max = 255) String displayName,
    @NotBlank String nip,
    @Size(max = 500) String address,
    @Size(max = 255) String googlePlaceId,
    @Size(max = 500) String formattedAddress,
    java.math.BigDecimal latitude,
    java.math.BigDecimal longitude,
    @Size(max = 14) String regon,
    @Size(max = 255) String email,
    @Size(max = 255) String representativeName,
    @Size(max = 255) String representativeRole,
    @Valid List<WorkExecutorBankAccountRequest> bankAccounts
) {}
