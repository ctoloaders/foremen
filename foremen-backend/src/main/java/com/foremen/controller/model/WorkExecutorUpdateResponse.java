package com.foremen.controller.model;

import java.util.List;

public record WorkExecutorUpdateResponse(Long id, String legalName, String displayName, String nip, String address,
                                         List<WorkExecutorBankAccountDto> bankAccounts) {}
