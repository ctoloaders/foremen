package com.foremen.service.procurement.externalorder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.springframework.http.HttpStatus;

import com.foremen.dao.model.ExternalOrderInstallmentEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.model.ExternalOrderInstallmentServiceModel;

/**
 * FOR-11-03 bug-report R6 #7, #8: pure rules of the payment schedule of an external order.
 *
 * <ul>
 *   <li>due date / deferral: a picked date, or {@code baseDate + days} (0..{@value #MAX_DEFERRAL_DAYS});</li>
 *   <li>installments: 2..{@value #MAX_INSTALLMENTS} parts, each with a date and an amount {@code > 0} with at
 *       most two decimals; the sum equals the payable gross to the grosz;</li>
 *   <li>paid part: the order's ledger payments are allocated to the parts in sequence order.</li>
 * </ul>
 */
public final class ExternalOrderSchedule {

    public static final String DAYS_INVALID = "error.externalOrder.schedule.daysInvalid";
    public static final String DATE_REQUIRED = "error.externalOrder.schedule.dateRequired";
    public static final String INSTALLMENT_INVALID = "error.externalOrder.schedule.installmentInvalid";
    public static final String INSTALLMENTS_SUM = "error.externalOrder.schedule.sumMismatch";
    public static final String INSTALLMENTS_COUNT = "error.externalOrder.schedule.partsCount";
    public static final int MAX_DEFERRAL_DAYS = 365;
    public static final int MAX_INSTALLMENTS = 24;

    public static final String PENDING = "PENDING";
    public static final String PARTIAL = "PARTIAL";
    public static final String PAID = "PAID";

    private ExternalOrderSchedule() {
    }

    /**
     * The due date: the picked date, else {@code base + days}.
     *
     * @throws ForemenApiException 400 {@value #DATE_REQUIRED} when both are missing, {@value #DAYS_INVALID} for
     *                             days outside 0..{@value #MAX_DEFERRAL_DAYS}
     */
    public static LocalDate resolveDueDate(LocalDate picked, Integer days, LocalDate base) {
        if (picked != null) {
            return picked;
        }
        if (days == null) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, DATE_REQUIRED);
        }
        if (days < 0 || days > MAX_DEFERRAL_DAYS) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, DAYS_INVALID);
        }
        return base.plusDays(days);
    }

    /**
     * Validates the parts against the payable gross; returns them ordered by due date.
     *
     * @throws ForemenApiException 400 {@value #INSTALLMENTS_COUNT}, {@value #INSTALLMENT_INVALID} or
     *                             {@value #INSTALLMENTS_SUM} (with the payable gross as the argument)
     */
    public static List<ExternalOrderInstallmentServiceModel> validateInstallments(
            List<ExternalOrderInstallmentServiceModel> parts, BigDecimal payableGross) {
        if (parts == null || parts.size() < 2 || parts.size() > MAX_INSTALLMENTS) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, INSTALLMENTS_COUNT);
        }
        BigDecimal sum = BigDecimal.ZERO;
        for (ExternalOrderInstallmentServiceModel p : parts) {
            if (p == null || p.dueDate() == null || p.amount() == null || p.amount().signum() <= 0
                    || p.amount().stripTrailingZeros().scale() > 2) {
                throw new ForemenApiException(HttpStatus.BAD_REQUEST, INSTALLMENT_INVALID);
            }
            sum = sum.add(p.amount());
        }
        if (payableGross == null || sum.compareTo(payableGross) != 0) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, INSTALLMENTS_SUM, payableGross);
        }
        List<ExternalOrderInstallmentServiceModel> sorted = new ArrayList<>(parts);
        sorted.sort(Comparator.comparing(ExternalOrderInstallmentServiceModel::dueDate));
        return sorted;
    }

    /** Allocates {@code ledgerPaid} to the parts in order; derives status and overdue per part. */
    public static List<ExternalOrderInstallmentServiceModel> allocate(
            List<ExternalOrderInstallmentEntity> parts, BigDecimal ledgerPaid, LocalDate today) {
        BigDecimal left = ledgerPaid == null ? BigDecimal.ZERO : ledgerPaid;
        List<ExternalOrderInstallmentServiceModel> out = new ArrayList<>(parts.size());
        for (ExternalOrderInstallmentEntity p : parts) {
            BigDecimal paid = left.min(p.getAmount()).max(BigDecimal.ZERO);
            left = left.subtract(paid);
            String status = paid.compareTo(p.getAmount()) >= 0 ? PAID : paid.signum() > 0 ? PARTIAL : PENDING;
            boolean overdue = !PAID.equals(status) && p.getDueDate().isBefore(today);
            out.add(new ExternalOrderInstallmentServiceModel(p.getId(), p.getSeq(), p.getDueDate(), p.getAmount(),
                    paid, status, overdue));
        }
        return out;
    }
}
