package com.foremen.dao.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * FOR-05-14 R1.1: bank account of a {@link WorkExecutorEntity}. Owned by the executor through a
 * unidirectional {@code executor_id} join column, so the audit serializer sees no back-reference.
 */
@Entity
@Table(name = "work_executor_bank_accounts")
@Getter
@Setter
@NoArgsConstructor
public class WorkExecutorBankAccountEntity extends BaseEntity {

    @Column(name = "account_number", nullable = false, length = 64)
    private String accountNumber;

    @Column(name = "bank_name")
    private String bankName;

    @Column(name = "currency", length = 3)
    private String currency;

    @Column(name = "is_default", nullable = false)
    private boolean defaultAccount;

    /**
     * FOR-05-14 R1.9: id of the matching bank-integration account, set by the linker only; never
     * exposed by a dashboard dataset.
     */
    @Column(name = "bank_account_id")
    private Long bankAccountId;
}
