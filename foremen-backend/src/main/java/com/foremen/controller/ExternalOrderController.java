package com.foremen.controller;

import java.time.LocalDate;
import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.foremen.config.security.RequiresPermission;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.model.ExternalOrderDocumentServiceModel;
import com.foremen.service.model.ExternalOrderLineServiceModel;
import com.foremen.service.model.ExternalOrderServiceExtendedModel;
import com.foremen.service.model.ExternalOrderServiceModel;
import com.foremen.service.procurement.access.ProcurementProjectAccess;
import com.foremen.service.procurement.externalorder.ExternalOrderLifecycleService;
import com.foremen.service.procurement.externalorder.ExternalOrderPaymentScheduleService;
import com.foremen.service.procurement.externalorder.ExternalOrderService;
import com.foremen.service.procurement.externalorder.QuickPurchaseService;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

/**
 * FOR-11-03 external orders (R11, R12, R14, R15, R21.2, R1.6).
 *
 * <p>ABAC: no class-level {@code @PermissionResource}; every handler has an explicit
 * {@link RequiresPermission} on {@code EXTERNAL_ORDERS}: READ for reads, CREATE for create, UPDATE for
 * header, lines, documents, send and cancel, DELETE for deleting a draft, APPROVE for the financier
 * actions {@code mark-paid}, {@code return} and {@code unmark-paid} (R15.7: a BUYER holds no APPROVE, a
 * FINANCIER holds no CREATE/UPDATE/DELETE). Purchase prices are returned only to money-privileged roles
 * (ADMIN, MANAGER, BUYER) and to the FINANCIER; any other caller gets 403 even if the matrix lets it in.
 * Project confinement is enforced inside the services.
 */
@RestController
@RequestMapping("/api/external-orders")
@RequiredArgsConstructor
public class ExternalOrderController {

    private static final String RESOURCE = "EXTERNAL_ORDERS";
    private static final String READ = "READ";
    private static final String CREATE = "CREATE";
    private static final String UPDATE = "UPDATE";
    private static final String DELETE = "DELETE";
    private static final String APPROVE = "APPROVE";

    private final ExternalOrderService service;
    private final ExternalOrderLifecycleService lifecycleService;
    private final QuickPurchaseService quickPurchaseService;
    private final ExternalOrderPaymentScheduleService scheduleService;
    private final ProcurementProjectAccess access;

    // ------------------------------------------------------------------ reads

    @GetMapping
    @RequiresPermission(resource = RESOURCE, operation = READ)
    @Operation(summary = "List external orders (filters through the standard query parameter)")
    public ResponseEntity<Page<ExternalOrderServiceModel>> find(
            Pageable pageable, @RequestParam(name = "query", required = false) String query) {
        requireMoneyAudience();
        return ResponseEntity.ok(service.find(pageable, query));
    }

    @GetMapping("/{id}")
    @RequiresPermission(resource = RESOURCE, operation = READ)
    @Operation(summary = "One external order with lines and documents")
    public ResponseEntity<ExternalOrderServiceExtendedModel> findById(@PathVariable Long id) {
        requireMoneyAudience();
        return ResponseEntity.ok(service.findById(id));
    }

    // ------------------------------------------------------------------ draft

    @PostMapping
    @RequiresPermission(resource = RESOURCE, operation = CREATE)
    @Operation(summary = "Create a draft external order (optionally with initial lines)")
    public ResponseEntity<ExternalOrderServiceExtendedModel> create(@Valid @RequestBody CreateRequest request) {
        requireMoneyAudience();
        ExternalOrderServiceExtendedModel model = new ExternalOrderServiceExtendedModel();
        model.setProjectId(request.projectId());
        model.setSellerId(request.sellerId());
        model.setPurchaseRequestId(request.purchaseRequestId());
        model.setAssignedBuyerId(request.assignedBuyerId());
        copyHeader(model, request.header());
        model.setLines(request.lines());
        return ResponseEntity.ok(service.create(model));
    }

    @PutMapping("/{id}")
    @RequiresPermission(resource = RESOURCE, operation = UPDATE)
    @Operation(summary = "Update the header of a draft")
    public ResponseEntity<ExternalOrderServiceExtendedModel> update(
            @PathVariable Long id, @Valid @RequestBody UpdateRequest request) {
        requireMoneyAudience();
        ExternalOrderServiceExtendedModel model = new ExternalOrderServiceExtendedModel();
        model.setProjectId(request.projectId());
        model.setSellerId(request.sellerId());
        model.setPurchaseRequestId(request.purchaseRequestId());
        model.setAssignedBuyerId(request.assignedBuyerId());
        copyHeader(model, request.header());
        return ResponseEntity.ok(service.update(id, model));
    }

    @PutMapping("/{id}/lines")
    @RequiresPermission(resource = RESOURCE, operation = UPDATE)
    @Operation(summary = "Replace all lines of a draft")
    public ResponseEntity<ExternalOrderServiceExtendedModel> replaceLines(
            @PathVariable Long id, @Valid @RequestBody LinesRequest request) {
        requireMoneyAudience();
        return ResponseEntity.ok(service.replaceLines(id, request.lines()));
    }

    @PutMapping("/{id}/documents")
    @RequiresPermission(resource = RESOURCE, operation = UPDATE)
    @Operation(summary = "Replace the linked supplier documents of a draft or sent order")
    public ResponseEntity<ExternalOrderServiceExtendedModel> replaceDocuments(
            @PathVariable Long id, @Valid @RequestBody DocumentsRequest request) {
        requireMoneyAudience();
        return ResponseEntity.ok(service.replaceDocuments(id, request.documents()));
    }

    @PutMapping("/{id}/payment-link")
    @RequiresPermission(resource = RESOURCE, operation = UPDATE)
    @Operation(summary = "Set or clear the payment link (DRAFT or SENT_FOR_PAYMENT)")
    public ResponseEntity<ExternalOrderServiceExtendedModel> setPaymentLink(
            @PathVariable Long id, @Valid @RequestBody PaymentLinkRequest request) {
        requireMoneyAudience();
        return ResponseEntity.ok(lifecycleService.setPaymentLink(id, request.paymentLink()));
    }

    /** FOR-11-03 bug-report R4 #12: planned ship / delivery dates, editable in every status but CANCELLED. */
    @PutMapping("/{id}/delivery-dates")
    @RequiresPermission(resource = RESOURCE, operation = UPDATE)
    @Operation(summary = "Set the planned ship and delivery dates of an order")
    public ResponseEntity<ExternalOrderServiceExtendedModel> setDeliveryDates(
            @PathVariable Long id, @RequestBody DeliveryDatesRequest request) {
        return ResponseEntity.ok(lifecycleService.setDeliveryDates(id, request.expectedShipDate(),
                request.expectedDeliveryDate()));
    }

    @PostMapping("/from-positions")
    @RequiresPermission(resource = RESOURCE, operation = CREATE)
    @Operation(summary = "Quick purchase: one DRAFT order per seller from WITH_BUYER positions of one project")
    public ResponseEntity<QuickPurchaseService.Result> createFromPositions(
            @Valid @RequestBody FromPositionsRequest request) {
        requireMoneyAudience();
        QuickPurchaseService.Header header = request.header() == null ? null
                : new QuickPurchaseService.Header(request.header().referenceNumber(),
                        request.header().expectedShipDate(), request.header().expectedDeliveryDate(),
                        request.header().deliveryCostNet(), request.header().deliveryVatRateId(),
                        request.header().note(),
                        com.foremen.service.procurement.externalorder.DeliveryAllocation.parse(
                                request.header().deliveryAllocation()));
        return ResponseEntity.ok(quickPurchaseService.createOrders(new QuickPurchaseService.Request(
                request.positionIds(), request.sellerByPosition(), request.sellerId(),
                request.acknowledgedPositionIds(), header,
                request.quantityByPosition(), request.purchaseNetByPosition(),
                request.deliveryShareExcludedByPosition(), request.purchaseVatRateByPosition())));
    }

    @DeleteMapping("/{id}")
    @RequiresPermission(resource = RESOURCE, operation = DELETE)
    @Operation(summary = "Delete a draft external order")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        requireMoneyAudience();
        service.deleteById(id);
        return ResponseEntity.noContent().build();
    }

    // ------------------------------------------------------------------ buyer actions

    @PostMapping("/{id}/send")
    @RequiresPermission(resource = RESOURCE, operation = UPDATE)
    @Operation(summary = "Send a draft to the financier for payment")
    public ResponseEntity<ExternalOrderServiceExtendedModel> send(@PathVariable Long id) {
        requireMoneyAudience();
        return ResponseEntity.ok(lifecycleService.send(id));
    }

    @PostMapping("/{id}/cancel")
    @RequiresPermission(resource = RESOURCE, operation = UPDATE)
    @Operation(summary = "Cancel a draft or an unpaid sent order")
    public ResponseEntity<ExternalOrderServiceExtendedModel> cancel(
            @PathVariable Long id, @Valid @RequestBody(required = false) CancelRequest request) {
        requireMoneyAudience();
        return ResponseEntity.ok(lifecycleService.cancel(id));
    }

    // ------------------------------------------------------------------ financier actions

    @PostMapping("/{id}/mark-paid")
    @RequiresPermission(resource = RESOURCE, operation = APPROVE)
    @Operation(summary = "Financier: mark a sent order as paid")
    public ResponseEntity<ExternalOrderServiceExtendedModel> markPaid(
            @PathVariable Long id, @Valid @RequestBody(required = false) MarkPaidRequest request) {
        requireMoneyAudience();
        if (request != null && "CASH".equalsIgnoreCase(request.method())) {
            // FOR-11-03 R6 #9: cash from a register of the cash-register dictionary, booked in the cash ledger.
            return ResponseEntity.ok(lifecycleService.markPaidInCash(id, request.paidDate(), request.note(),
                    request.cashAccountId(), request.amount()));
        }
        return ResponseEntity.ok(lifecycleService.markPaid(id,
                request == null ? null : request.paidDate(), request == null ? null : request.note()));
    }

    /**
     * FOR-11-03 R6 #7, #8: due date, deferral (date or days) or installment plan, set by the buyer. A deferral or a
     * plan moves a sent order to {@code PAYMENT_SCHEDULED}.
     */
    @PutMapping("/{id}/payment-schedule")
    @RequiresPermission(resource = RESOURCE, operation = UPDATE)
    @Operation(summary = "Buyer: set the payment due date, a deferral or an installment plan")
    public ResponseEntity<ExternalOrderServiceExtendedModel> setPaymentSchedule(
            @PathVariable Long id, @Valid @RequestBody PaymentScheduleRequest request) {
        requireMoneyAudience();
        return ResponseEntity.ok(scheduleService.apply(id, request.toInput()));
    }

    /** FOR-11-03 R6 #8: the same as {@link #setPaymentSchedule} for the financier (APPROVE, no UPDATE grant). */
    @PutMapping("/{id}/payment-schedule/financier")
    @RequiresPermission(resource = RESOURCE, operation = APPROVE)
    @Operation(summary = "Financier: set the payment due date, a deferral or an installment plan")
    public ResponseEntity<ExternalOrderServiceExtendedModel> setPaymentScheduleByFinancier(
            @PathVariable Long id, @Valid @RequestBody PaymentScheduleRequest request) {
        requireMoneyAudience();
        return ResponseEntity.ok(scheduleService.apply(id, request.toInput()));
    }

    @PostMapping("/{id}/return")
    @RequiresPermission(resource = RESOURCE, operation = APPROVE)
    @Operation(summary = "Financier: return a sent order to the buyer with a reason")
    public ResponseEntity<ExternalOrderServiceExtendedModel> returnToBuyer(
            @PathVariable Long id, @Valid @RequestBody ReturnRequest request) {
        requireMoneyAudience();
        return ResponseEntity.ok(lifecycleService.returnToBuyer(id, request.reason()));
    }

    @PostMapping("/{id}/unmark-paid")
    @RequiresPermission(resource = RESOURCE, operation = APPROVE)
    @Operation(summary = "Financier: revert a hand-marked paid order to sent")
    public ResponseEntity<ExternalOrderServiceExtendedModel> unmarkPaid(@PathVariable Long id) {
        requireMoneyAudience();
        return ResponseEntity.ok(lifecycleService.unmarkPaid(id));
    }

    // ------------------------------------------------------------------ requests

    /** Optional header fields shared by create and update. */
    public record Header(@Size(max = 100) String referenceNumber, @Size(max = 1000) String orderLink,
                         java.math.BigDecimal deliveryCostNet, Long deliveryVatRateId,
                         LocalDate expectedShipDate, LocalDate expectedDeliveryDate,
                         @Size(max = 1000) String note, @Size(max = 1000) String paymentLink,
                         @Size(max = 16) String deliveryAllocation) {
        /** Pre-FOR-11-07b shape: no delivery distribution mode. */
        public Header(String referenceNumber, String orderLink, java.math.BigDecimal deliveryCostNet,
                      Long deliveryVatRateId, LocalDate expectedShipDate, LocalDate expectedDeliveryDate,
                      String note, String paymentLink) {
            this(referenceNumber, orderLink, deliveryCostNet, deliveryVatRateId, expectedShipDate,
                    expectedDeliveryDate, note, paymentLink, null);
        }
    }

    /** Body of {@code PUT /{id}/payment-link}; {@code null} or blank clears the link. */
    public record DeliveryDatesRequest(LocalDate expectedShipDate, LocalDate expectedDeliveryDate) {
    }

    public record PaymentLinkRequest(@Size(max = 1000) String paymentLink) {
    }

    /** Body of {@code POST /from-positions} (FOR-11-06 R11.2); there is no {@code createShipment} flag. */
    public record FromPositionsRequest(@NotNull @Size(min = 1, max = 200) List<Long> positionIds,
                                       java.util.Map<Long, Long> sellerByPosition, Long sellerId,
                                       java.util.Set<Long> acknowledgedPositionIds, @Valid Header header,
                                       java.util.Map<Long, java.math.BigDecimal> quantityByPosition,
                                       java.util.Map<Long, java.math.BigDecimal> purchaseNetByPosition,
                                       java.util.Map<Long, Boolean> deliveryShareExcludedByPosition,
                                       java.util.Map<Long, Long> purchaseVatRateByPosition) {
    }

    public record CreateRequest(@NotNull Long projectId, @NotNull Long sellerId, Long purchaseRequestId,
                                Long assignedBuyerId, @Valid Header header,
                                @Size(max = 200) List<ExternalOrderLineServiceModel> lines) {
    }

    public record UpdateRequest(Long projectId, Long sellerId, Long purchaseRequestId, Long assignedBuyerId,
                                @Valid Header header) {
    }

    public record LinesRequest(@NotNull @Size(max = 200) List<ExternalOrderLineServiceModel> lines) {
    }

    public record DocumentsRequest(@NotNull @Size(max = 50) List<ExternalOrderDocumentServiceModel> documents) {
    }

    public record CancelRequest(@Size(max = 500) String reason) {
    }

    /**
     * Body of {@code POST /{id}/mark-paid}. {@code method} {@code CASH} (FOR-11-03 R6 #9) needs {@code cashAccountId}
     * and books a cash-ledger entry of {@code amount} (default: the amount still to pay); any other value keeps the
     * hand mark.
     */
    public record MarkPaidRequest(LocalDate paidDate, @Size(max = 500) String note, @Size(max = 16) String method,
                                  Long cashAccountId, java.math.BigDecimal amount) {
        public MarkPaidRequest(LocalDate paidDate, String note) {
            this(paidDate, note, null, null, null);
        }
    }

    /** Body of {@code PUT /{id}/payment-schedule}: {@code mode} NONE (plain due date), DEFERRAL or INSTALLMENTS. */
    public record PaymentScheduleRequest(
            @NotNull ExternalOrderPaymentScheduleService.Mode mode, LocalDate paymentDueDate, Integer deferralDays,
            @Size(max = 24) List<com.foremen.service.model.ExternalOrderInstallmentServiceModel> installments) {
        ExternalOrderPaymentScheduleService.Input toInput() {
            return new ExternalOrderPaymentScheduleService.Input(mode, paymentDueDate, deferralDays, installments);
        }
    }

    public record ReturnRequest(@NotBlank @Size(max = 500) String reason) {
    }

    // ------------------------------------------------------------------ helpers

    private static void copyHeader(ExternalOrderServiceExtendedModel model, Header h) {
        if (h == null) {
            return;
        }
        model.setReferenceNumber(h.referenceNumber());
        model.setOrderLink(h.orderLink());
        model.setDeliveryCostNet(h.deliveryCostNet());
        model.setDeliveryVatRateId(h.deliveryVatRateId());
        model.setExpectedShipDate(h.expectedShipDate());
        model.setExpectedDeliveryDate(h.expectedDeliveryDate());
        model.setNote(h.note());
        model.setPaymentLink(h.paymentLink());
        model.setDeliveryAllocation(
                com.foremen.service.procurement.externalorder.DeliveryAllocation.parse(h.deliveryAllocation()));
    }

    /**
     * Purchase prices leave the API only to ADMIN, MANAGER, BUYER and FINANCIER. No client role holds a
     * grant, but the check is repeated here so a mis-seeded matrix cannot leak them.
     */
    private void requireMoneyAudience() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (!access.isMoneyPrivileged(auth) && !access.isOrderPaymentRole(auth)) {
            throw new ForemenApiException(HttpStatus.FORBIDDEN, "error.access.denied");
        }
    }
}
