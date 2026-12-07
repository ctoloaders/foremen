package com.foremen.controller.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import com.foremen.dao.model.RequestStatus;

/** List/read/response DTO for a purchase request; derived {@code status}, {@code overdue}, {@code positionCount}. */
public record PurchaseRequestDtoModel(
        Long id,
        Long projectId,
        Long deliveryCategoryId,
        String referenceNumber,
        String referenceLink,
        LocalDate expectedDeliveryDate,
        Long assignedBuyerId,
        String assignedBuyerName,
        String notes,
        RequestStatus status,
        boolean overdue,
        int positionCount,
        // FOR-11-07b (R21.1), appended and nullable; the five money fields are null for non money-privileged callers.
        Long proformaId,
        String proformaNumber,
        String managerName,
        Integer toPurchaseCount,
        BigDecimal saleLimitNet,
        BigDecimal plannedPurchaseNet,
        BigDecimal purchaseVat,
        BigDecimal saleNet,
        BigDecimal saleVat,
        // FOR-11-07b: audit creation timestamp (BaseEntity.createdDate), nullable.
        LocalDateTime createdDate
) {}
