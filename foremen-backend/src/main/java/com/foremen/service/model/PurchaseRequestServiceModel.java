package com.foremen.service.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import com.foremen.dao.model.RequestStatus;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Read-path service model for a purchase request (FOR-11-00 R11). {@code status}, {@code overdue}
 * and {@code positionCount} are derived on read and never persisted; no Money_Field is exposed.
 */
@Data
@NoArgsConstructor
public class PurchaseRequestServiceModel {
    private Long id;
    private Long projectId;
    private Long deliveryCategoryId;
    private String referenceNumber;
    private String referenceLink;
    private LocalDate expectedDeliveryDate;
    private Long assignedBuyerId;
    private String assignedBuyerName;
    private String notes;
    private RequestStatus status;
    private boolean overdue;
    private int positionCount;
    // FOR-11-07b (R21.1): appended, nullable. Filled by PurchaseRequestListAssembler on the read path.
    private Long proformaId;
    private String proformaNumber;
    private String managerName;
    private Integer toPurchaseCount;
    /** Money fields: null unless the caller is ADMIN, MANAGER or BUYER. */
    private BigDecimal saleLimitNet;
    private BigDecimal plannedPurchaseNet;
    private BigDecimal purchaseVat;
    private BigDecimal saleNet;
    private BigDecimal saleVat;
    /** FOR-11-07b: audit creation timestamp (BaseEntity.createdDate). */
    private LocalDateTime createdDate;
}
