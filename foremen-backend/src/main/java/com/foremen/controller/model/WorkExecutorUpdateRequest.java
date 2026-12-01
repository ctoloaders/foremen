package com.foremen.controller.model;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

public record WorkExecutorUpdateRequest(
    @NotBlank @Size(max = 255) String legalName,
    @NotBlank @Size(max = 255) String displayName,
    @NotBlank String nip,
    @Size(max = 500) String address,
    @Valid List<WorkExecutorBankAccountRequest> bankAccounts
) {}
