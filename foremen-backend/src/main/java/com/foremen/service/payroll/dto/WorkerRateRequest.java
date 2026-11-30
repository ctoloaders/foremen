package com.foremen.service.payroll.dto;

import java.math.BigDecimal;

/** The worker type and seniority percent edited from the payroll card. Seniority is a fraction. */
public record WorkerRateRequest(Long workerTypeId, BigDecimal seniorityPct) {
}
