package com.foremen.service.model;

public record WorkExecutorBankAccountModel(Long id, String accountNumber, String bankName, String currency,
                                           boolean defaultAccount, Long bankAccountId) {
}
