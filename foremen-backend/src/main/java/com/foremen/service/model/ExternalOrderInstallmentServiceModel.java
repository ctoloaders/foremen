package com.foremen.service.model;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * FOR-11-03 bug-report R6 #8: one installment of an external order. On write only {@code dueDate} and
 * {@code amount} are read; {@code id}, {@code seq}, {@code paidAmount}, {@code status} and {@code overdue} are
 * output.
 *
 * @param overdue nullable {@link Boolean}, not a primitive: the write body omits it and Jackson's
 *                {@code FAIL_ON_NULL_FOR_PRIMITIVES} would answer 400
 * @param status {@code PENDING}, {@code PARTIAL} or {@code PAID}, from the allocation of the ledger payments
 */
public record ExternalOrderInstallmentServiceModel(Long id, Integer seq, LocalDate dueDate, BigDecimal amount,
                                                   BigDecimal paidAmount, String status, Boolean overdue) {
}
