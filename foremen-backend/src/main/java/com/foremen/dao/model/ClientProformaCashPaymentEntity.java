package com.foremen.dao.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * FOR-11-07 (R4.3, R4.4, R13.2): a cash payment received against a client proforma
 * ({@code client_proforma_cash_payments}, changeset 398). Never deleted, only voided; a voided row no
 * longer counts towards the paid amount.
 */
@Entity
@Table(name = "client_proforma_cash_payments")
@Getter
@Setter
@NoArgsConstructor
public class ClientProformaCashPaymentEntity extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "proforma_id", nullable = false, updatable = false)
    private ClientProformaEntity proforma;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal amount;

    @Column(name = "paid_on", nullable = false)
    private LocalDate paidOn;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "received_by_user_id")
    private UserEntity receivedBy;

    @Column(length = 500)
    private String note;

    @Column(nullable = false)
    private boolean voided;

    @Column(name = "void_reason", length = 500)
    private String voidReason;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "voided_by")
    private UserEntity voidedBy;

    @Column(name = "voided_at")
    private OffsetDateTime voidedAt;
    /**
     * FOR-11-07 bug-report R1 #1: the payment has a SYSTEM cash income linked to the proforma; it is counted
     * through that link, not through the cash sum.
     */
    @Column(name = "ledger_linked", nullable = false)
    private boolean ledgerLinked;

    /** FOR-11-07 bug-report R2 #5: {@code CASH} (default) or {@code BANK_EXPECTED} (awaits its bank line). */
    @Column(name = "method", nullable = false, length = 16)
    private String method = "CASH";
}
