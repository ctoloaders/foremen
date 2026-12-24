package com.foremen.service.procurement.externalorder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import com.foremen.dao.model.ExternalOrderInstallmentEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.model.ExternalOrderInstallmentServiceModel;

/** FOR-11-03 bug-report R6 #7, #8: due date / deferral days, installment sum rule, allocation and status machine. */
class ExternalOrderScheduleTest {

    private static final LocalDate BASE = LocalDate.of(2026, 3, 10);

    private static ExternalOrderInstallmentServiceModel part(String date, String amount) {
        return new ExternalOrderInstallmentServiceModel(null, null, LocalDate.parse(date), new BigDecimal(amount),
                null, null, false);
    }

    private static void assertBadRequest(Runnable call, String key) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(ForemenApiException.class, e -> {
            assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(e.getMessage()).contains(key);
        });
    }

    @Test
    void dueDateIsThePickedDateOrTheBasePlusDays() {
        assertThat(ExternalOrderSchedule.resolveDueDate(LocalDate.of(2026, 4, 1), 14, BASE))
                .isEqualTo(LocalDate.of(2026, 4, 1));
        assertThat(ExternalOrderSchedule.resolveDueDate(null, 14, BASE)).isEqualTo(LocalDate.of(2026, 3, 24));
        assertThat(ExternalOrderSchedule.resolveDueDate(null, 0, BASE)).isEqualTo(BASE);
        assertThat(ExternalOrderSchedule.resolveDueDate(null, 365, BASE)).isEqualTo(BASE.plusDays(365));
    }

    @Test
    void deferralNeedsADateOrValidDays() {
        assertBadRequest(() -> ExternalOrderSchedule.resolveDueDate(null, null, BASE),
                ExternalOrderSchedule.DATE_REQUIRED);
        assertBadRequest(() -> ExternalOrderSchedule.resolveDueDate(null, -1, BASE),
                ExternalOrderSchedule.DAYS_INVALID);
        assertBadRequest(() -> ExternalOrderSchedule.resolveDueDate(null, 366, BASE),
                ExternalOrderSchedule.DAYS_INVALID);
    }

    @Test
    void installmentsMustSumToThePayableToTheGrosz() {
        BigDecimal payable = new BigDecimal("1000.00");
        List<ExternalOrderInstallmentServiceModel> sorted = ExternalOrderSchedule.validateInstallments(
                List.of(part("2026-05-01", "600.00"), part("2026-04-01", "400")), payable);
        assertThat(sorted).extracting(ExternalOrderInstallmentServiceModel::dueDate)
                .containsExactly(LocalDate.of(2026, 4, 1), LocalDate.of(2026, 5, 1));

        assertBadRequest(() -> ExternalOrderSchedule.validateInstallments(
                List.of(part("2026-04-01", "400.00"), part("2026-05-01", "599.99")), payable),
                ExternalOrderSchedule.INSTALLMENTS_SUM);
        assertBadRequest(() -> ExternalOrderSchedule.validateInstallments(
                List.of(part("2026-04-01", "400.00"), part("2026-05-01", "600.01")), payable),
                ExternalOrderSchedule.INSTALLMENTS_SUM);
    }

    @Test
    void installmentsNeedTwoPartsAndValidRows() {
        BigDecimal payable = new BigDecimal("100.00");
        assertBadRequest(() -> ExternalOrderSchedule.validateInstallments(List.of(part("2026-04-01", "100")), payable),
                ExternalOrderSchedule.INSTALLMENTS_COUNT);
        assertBadRequest(() -> ExternalOrderSchedule.validateInstallments(null, payable),
                ExternalOrderSchedule.INSTALLMENTS_COUNT);
        assertBadRequest(() -> ExternalOrderSchedule.validateInstallments(
                List.of(part("2026-04-01", "100"), part("2026-05-01", "0")), payable),
                ExternalOrderSchedule.INSTALLMENT_INVALID);
        assertBadRequest(() -> ExternalOrderSchedule.validateInstallments(
                List.of(part("2026-04-01", "50.005"), part("2026-05-01", "49.995")), payable),
                ExternalOrderSchedule.INSTALLMENT_INVALID);
        assertBadRequest(() -> ExternalOrderSchedule.validateInstallments(
                List.of(new ExternalOrderInstallmentServiceModel(null, null, null, new BigDecimal("50"), null, null,
                        false), part("2026-05-01", "50")), payable),
                ExternalOrderSchedule.INSTALLMENT_INVALID);
    }

    @Test
    void ledgerPaymentsAreAllocatedToThePartsInOrder() {
        ExternalOrderInstallmentEntity first = entity(1, "2026-03-01", "400.00");
        ExternalOrderInstallmentEntity second = entity(2, "2026-04-01", "600.00");
        List<ExternalOrderInstallmentServiceModel> out = ExternalOrderSchedule.allocate(
                List.of(first, second), new BigDecimal("500.00"), BASE);
        assertThat(out.get(0).status()).isEqualTo(ExternalOrderSchedule.PAID);
        assertThat(out.get(0).overdue()).isFalse();
        assertThat(out.get(1).status()).isEqualTo(ExternalOrderSchedule.PARTIAL);
        assertThat(out.get(1).paidAmount()).isEqualByComparingTo("100.00");
        assertThat(out.get(1).overdue()).isFalse();

        List<ExternalOrderInstallmentServiceModel> unpaid = ExternalOrderSchedule.allocate(
                List.of(first, second), BigDecimal.ZERO, BASE);
        assertThat(unpaid.get(0).status()).isEqualTo(ExternalOrderSchedule.PENDING);
        assertThat(unpaid.get(0).overdue()).isTrue();
    }

    @Test
    void scheduledStatusSitsBetweenSentAndPaid() {
        var s = ExternalOrderStatus.SENT_FOR_PAYMENT;
        var sch = ExternalOrderStatus.PAYMENT_SCHEDULED;
        assertThat(ExternalOrderStatusMachine.canTransition(s, sch)).isTrue();
        assertThat(ExternalOrderStatusMachine.canTransition(sch, s)).isTrue();
        assertThat(ExternalOrderStatusMachine.canTransition(sch, ExternalOrderStatus.PAID)).isTrue();
        assertThat(ExternalOrderStatusMachine.canTransition(sch, ExternalOrderStatus.DRAFT)).isTrue();
        assertThat(ExternalOrderStatusMachine.canTransition(sch, ExternalOrderStatus.CANCELLED)).isTrue();
        assertThat(ExternalOrderStatusMachine.canTransition(ExternalOrderStatus.PAID, sch)).isTrue();
        assertThat(ExternalOrderStatusMachine.canTransition(ExternalOrderStatus.DRAFT, sch)).isFalse();
        assertThat(sch.isCommitted()).isTrue();
        assertThat(sch.isAwaitingPayment()).isTrue();
        assertThat(ExternalOrderStatus.PAID.isAwaitingPayment()).isFalse();
    }

    private static ExternalOrderInstallmentEntity entity(int seq, String date, String amount) {
        ExternalOrderInstallmentEntity e = new ExternalOrderInstallmentEntity();
        e.setId((long) seq);
        e.setSeq(seq);
        e.setDueDate(LocalDate.parse(date));
        e.setAmount(new BigDecimal(amount));
        return e;
    }
}
