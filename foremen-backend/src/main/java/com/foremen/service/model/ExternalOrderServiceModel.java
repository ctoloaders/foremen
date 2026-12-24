package com.foremen.service.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

import com.foremen.service.procurement.externalorder.ExternalOrderStatus;
import com.foremen.service.procurement.externalorder.PaidSource;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * FOR-11-03 (R11.1, R11.5): header model of an external order with the derived totals. Carries
 * purchase-side money: exposed only to money-privileged roles (re-checked by the controller).
 */
@Data
@NoArgsConstructor
public class ExternalOrderServiceModel {

    private Long id;
    private Long projectId;
    private String projectName;
    private Long purchaseRequestId;
    private Long sellerId;
    private String sellerNameRU;
    private String sellerNamePL;
    private ExternalOrderStatus status;
    private String referenceNumber;
    private String orderLink;
    /** FOR-11-06 (R9): payment page URL; the model is exposed to money-privileged roles only. */
    private String paymentLink;
    private BigDecimal deliveryCostNet;
    private Long deliveryVatRateId;
    private LocalDate expectedShipDate;
    /** FOR-11-03 R6 #7: the seller's payment due date (the last installment date when a plan exists). */
    private LocalDate paymentDueDate;
    /** FOR-11-03 R6 #8: the deferral in days when it was entered as a number; null when a date was picked. */
    private Integer paymentDeferralDays;
    /** FOR-11-03 R6 #7: the order awaits payment and its due date (or an unpaid installment's) has passed. */
    private boolean paymentOverdue;
    /** FOR-11-03 R6 #8: number of installments (0 without a plan). */
    private int installmentCount;
    /** FOR-11-03 R6 #9: the order has a cash-ledger payment (EXTERNAL_ORDER_CASH); unmark voids it. Detail only. */
    private boolean cashPaid;
    private LocalDate expectedDeliveryDate;
    private Long assignedBuyerId;
    private String assignedBuyerName;
    private String note;
    private String returnReason;
    private OffsetDateTime sentAt;
    private OffsetDateTime paidAt;
    private OffsetDateTime cancelledAt;
    private PaidSource paidSource;
    private Long paidById;
    private String paidNote;

    // --- derived, not persisted (R11.5) ---
    private int lineCount;
    private BigDecimal linesNet;
    private BigDecimal linesVat;
    private BigDecimal linesGross;
    private BigDecimal deliveryGross;
    private BigDecimal payableGross;
    /**
     * Σ {@code EXTERNAL_ORDER_PAYMENT} link amounts (R11.5). Filled on list reads too (FOR-11-03 bug-report R4 #8:
     * the board shows paid / total).
     */
    private BigDecimal ledgerPaidGross;
    private boolean overdue;
    // --- FOR-11-07b (R21.2): read-only extras of the supplies tab, filled on reads ---
    /** Latest non-cancelled shipment carrying a position of the order. */
    private Long shipmentId;
    /** Tracking number of that shipment. */
    private String shipmentNumber;
    /** A line's position material has a seller other than the order seller (the buyer reassigned it). */
    private boolean hasSellerChange;
    private java.util.List<Long> requestIds = java.util.List.of();
    private java.util.List<String> requestNumbers = java.util.List.of();
    /** Lines whose position was added by the buyer. */
    private int extrasCount;
    /** Sum of line quantity x position sale price; null unless the caller is ADMIN, MANAGER, BUYER or FINANCIER. */
    private BigDecimal saleNet;
    /** Non-cancelled materials proforma holding the order's extra positions. */
    private Long extrasProformaId;
    /** FOR-11-07b (R21.5): PROPORTIONAL (default) or EQUAL; null on input keeps the current value. */
    private com.foremen.service.procurement.externalorder.DeliveryAllocation deliveryAllocation;
}
