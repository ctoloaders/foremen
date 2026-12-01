package com.foremen.controller.model;

public record WorkExecutorBankAccountDto(Long id, String accountNumber, String bankName, String currency,
                                         boolean defaultAccount, Long bankAccountId) {}
