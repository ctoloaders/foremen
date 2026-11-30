package com.foremen.service.payroll.dto;

import java.time.LocalDate;

import com.foremen.dao.model.PaymentChannel;

/**
 * One row of the company payroll payments tab.
 *
 * @param bankLinked {@code true} when a bank transfer already has a linked bank line
 */
public record PayrollPayoutListItemDto(
        Long id,
        LocalDate payoutDate,
        Long workerId,
        String workerName,
        LocalDate periodFrom,
        LocalDate periodTo,
        PaymentChannel paymentChannel,
        boolean bankLinked) {
}
