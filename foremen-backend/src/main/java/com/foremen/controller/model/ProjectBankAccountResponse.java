package com.foremen.controller.model;

/** The stored payee number and the executor account it came from. */
public record ProjectBankAccountResponse(Long projectId, String bankAccount, Long workExecutorBankAccountId) {}
