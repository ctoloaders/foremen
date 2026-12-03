package com.foremen.controller.model;

/** The executor bank account to use as the project's payee; {@code null} clears it. */
public record ProjectBankAccountRequest(Long workExecutorBankAccountId) {}
