package com.foremen.dao.model;

import java.math.BigDecimal;
import java.time.LocalDate;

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
 * FOR-11-03 bug-report R6 #8: one part of the installment plan of an external order. A child of
 * {@code EXTERNAL_ORDERS} (guarded by it, no own permission resource). The paid part is not stored: the order's
 * ledger payments are allocated to the parts in {@code seq} order.
 */
@Entity
@Table(name = "external_order_installments")
@Getter
@Setter
@NoArgsConstructor
public class ExternalOrderInstallmentEntity extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "external_order_id", nullable = false)
    private ExternalOrderEntity externalOrder;

    @Column(nullable = false)
    private int seq;

    @Column(name = "due_date", nullable = false)
    private LocalDate dueDate;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal amount;
}
