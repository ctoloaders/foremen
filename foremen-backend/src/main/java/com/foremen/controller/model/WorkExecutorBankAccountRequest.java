package com.foremen.controller.model;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record WorkExecutorBankAccountRequest(
    @NotBlank @Size(max = 64) String accountNumber,
    @Size(max = 255) String bankName,
    @Size(max = 3) String currency,
    boolean defaultAccount
) {}
