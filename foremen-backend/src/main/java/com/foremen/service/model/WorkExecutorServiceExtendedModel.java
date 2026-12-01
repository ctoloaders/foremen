package com.foremen.service.model;

import java.util.List;

public record WorkExecutorServiceExtendedModel(Long id, String legalName, String displayName, String nip,
                                               String address, List<WorkExecutorBankAccountModel> bankAccounts) {
}
