package com.foremen.controller.model;

/** One bank account of the project's work executor, as offered in the project edit form. */
public record ProjectExecutorBankAccountDto(
        Long id,
        /** Masked number: only the last four characters are shown. */
        String maskedNumber,
        String bankName,
        String currency,
        boolean defaultAccount
) {}
