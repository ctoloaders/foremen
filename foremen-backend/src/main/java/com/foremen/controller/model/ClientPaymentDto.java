package com.foremen.controller.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import com.foremen.service.clientpayment.ClientPaymentKind;
import com.foremen.service.clientpayment.DisplayStatus;
import com.foremen.service.payment.ScheduleStatus;

/**
 * FOR-11-06 (R1.3, R1.4, R1.7): the staff read DTO of a unified client payment. A common block plus
 * exactly one per-kind block: {@link WorksBlock} for {@code WORKS}, {@link ProformaBlock} for
 * {@code MATERIALS}; the other is {@code null}.
 *
 * @param status               kind-independent display status (via {@code ClientPaymentStatusMapper})
 * @param storedStatus         the per-kind stored status name
 * @param effectiveBankAccount project account, else company account, else null (R4.4)
 */
public record ClientPaymentDto(
        Long id,
        Long projectId,
        ClientPaymentKind kind,
        DisplayStatus status,
        String storedStatus,
        boolean overdue,
        LocalDate dueDate,
        String currency,
        BigDecimal amountGross,
        BigDecimal paidGross,
        BigDecimal remainingGross,
        String note,
        String effectiveBankAccount,
        WorksBlock works,
        ProformaBlock proforma) implements ClientPaymentView {

    /** Works tranche detail. */
    public record WorksBlock(Long trancheId, Long scheduleId, Integer seqNo, ScheduleStatus scheduleStatus) {
    }

    /**
     * Materials proforma detail. {@code bankAccountSnapshot} is the account frozen at issue (R4.6),
     * null for a draft.
     */
    public record ProformaBlock(
            Long proformaId,
            String number,
            LocalDate issueDate,
            BigDecimal totalNet,
            BigDecimal totalVat,
            OffsetDateTime releasedAt,
            OffsetDateTime cancelledAt,
            String cancelReason,
            String pdfLanguage,
            boolean hasPdf,
            String bankAccountSnapshot,
            List<ClientPaymentLineSummaryDto> lines,
            List<PaymentSummary> payments,
            BigDecimal deliveryNet,
            Long deliveryVatRateId,
            List<com.foremen.service.clientpayment.ProformaCashPaymentService.CashPaymentView> cashPayments,
            List<Long> positionIds,
            com.foremen.service.procurement.proforma.ProformaType type,
            PurchaseDraft purchaseDraft) {

        public ProformaBlock withCashPayments(
                List<com.foremen.service.clientpayment.ProformaCashPaymentService.CashPaymentView> cash) {
            return new ProformaBlock(proformaId, number, issueDate, totalNet, totalVat, releasedAt, cancelledAt,
                    cancelReason, pdfLanguage, hasPdf, bankAccountSnapshot, lines, payments, deliveryNet,
                    deliveryVatRateId, cash, positionIds, type, purchaseDraft);
        }

        public ProformaBlock withPurchaseDraft(PurchaseDraft draft) {
            return new ProformaBlock(proformaId, number, issueDate, totalNet, totalVat, releasedAt, cancelledAt,
                    cancelReason, pdfLanguage, hasPdf, bankAccountSnapshot, lines, payments, deliveryNet,
                    deliveryVatRateId, cashPayments, positionIds, type, draft);
        }
    }

    /**
     * FOR-06-14 (R2.10): the stored state of a Materials_Draft, STAFF detail only: mode, VAT, Markup, the source
     * purchase lines with their edited prices and the edited day prices.
     */
    public record PurchaseDraft(
            com.foremen.service.procurement.proforma.ProformaPurchaseMode mode,
            Long vatRateId,
            BigDecimal markupPercent,
            List<PurchaseDraftSource> sources,
            List<PurchaseDraftDay> dayOverrides) {
    }

    /** One source purchase line of a Materials_Draft. */
    public record PurchaseDraftSource(
            Long procurementLineId,
            LocalDate day,
            String name,
            BigDecimal quantity,
            String unitName,
            BigDecimal purchaseGross,
            BigDecimal clientGrossOverride) {
    }

    /** One edited Day_Mode price. */
    public record PurchaseDraftDay(LocalDate day, BigDecimal clientGross) {
    }

    /** Returns a copy with the proforma block replaced. */
    public ClientPaymentDto withProforma(ProformaBlock block) {
        return new ClientPaymentDto(id, projectId, kind, status, storedStatus, overdue, dueDate, currency,
                amountGross, paidGross, remainingGross, note, effectiveBankAccount, works, block);
    }

    /**
     * FOR-11-03 (R23.3, R24.5): one bank-ledger payment applied to the proforma, STAFF detail only. {@code transactionId} lets the UI open
     * the ledger entry (one proforma can be paid by several entries). Carries no
     * counterparty name, account or IBAN. Filled on the by-id read; empty on list reads.
     */
    public record PaymentSummary(Long linkId, Long transactionId, LocalDate bookingDate, BigDecimal amount,
            String title) {
    }
}
