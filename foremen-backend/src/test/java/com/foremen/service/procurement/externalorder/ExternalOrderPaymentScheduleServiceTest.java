package com.foremen.service.procurement.externalorder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

import com.foremen.dao.ExternalOrderDocumentDao;
import com.foremen.dao.ExternalOrderInstallmentDao;
import com.foremen.dao.ExternalOrderLineDao;
import com.foremen.dao.model.ExternalOrderDocumentEntity;
import com.foremen.dao.model.ExternalOrderEntity;
import com.foremen.dao.model.ExternalOrderInstallmentEntity;
import com.foremen.dao.model.ExternalOrderLineEntity;
import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.ProcurementDocumentEntity;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.PurchasePositionEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.model.ExternalOrderInstallmentServiceModel;
import com.foremen.service.model.mapper.ExternalOrderServiceMapper;
import com.foremen.service.procurement.externalorder.ExternalOrderPaymentScheduleService.Input;
import com.foremen.service.procurement.externalorder.ExternalOrderPaymentScheduleService.Mode;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

/** FOR-11-03 bug-report R6 #7, #8: due date, deferral (date / days), installments and the PAYMENT_SCHEDULED move. */
class ExternalOrderPaymentScheduleServiceTest {

    private static final Long ID = 9L;
    private static final LocalDate TODAY = LocalDate.of(2026, 3, 10);

    private final EntityManager em = mock(EntityManager.class);
    private final ExternalOrderLineDao lineDao = mock(ExternalOrderLineDao.class);
    private final ExternalOrderDocumentDao documentDao = mock(ExternalOrderDocumentDao.class);
    private final ExternalOrderInstallmentDao installmentDao = mock(ExternalOrderInstallmentDao.class);
    private final ExternalOrderService orderService = mock(ExternalOrderService.class);
    private final ExternalOrderPaymentService payment = mock(ExternalOrderPaymentService.class);
    private final PositionOrderSyncService sync = mock(PositionOrderSyncService.class);
    private final ExternalOrderServiceMapper mapper = mock(ExternalOrderServiceMapper.class);
    private final ExternalOrderPaymentScheduleService service = new ExternalOrderPaymentScheduleService(
            em, lineDao, documentDao, installmentDao, orderService, payment, sync, mapper);

    private ExternalOrderEntity order;

    @BeforeEach
    void setUp() {
        ProjectEntity project = new ProjectEntity();
        project.setId(3L);
        order = new ExternalOrderEntity();
        order.setId(ID);
        order.setProject(project);
        order.setDeliveryCostNet(BigDecimal.ZERO);
        order.setStatus(ExternalOrderStatus.SENT_FOR_PAYMENT);
        PurchasePositionEntity position = new PurchasePositionEntity();
        position.setId(21L);
        position.setStatus(PositionStatus.ORDERED);
        ExternalOrderLineEntity line = new ExternalOrderLineEntity();
        line.setPosition(position);
        line.setQuantity(new BigDecimal("2"));
        line.setUnitPurchaseNet(new BigDecimal("50.00"));
        when(em.find(ExternalOrderEntity.class, ID, LockModeType.PESSIMISTIC_WRITE)).thenReturn(order);
        when(lineDao.findByExternalOrderId(ID)).thenReturn(List.of(line)); // payable gross 100.00 (no VAT)
        when(documentDao.findByExternalOrderId(ID)).thenReturn(List.of());
        when(orderService.serializeEntity(any())).thenReturn("{}");
        when(payment.today()).thenReturn(TODAY);
    }

    private static ExternalOrderInstallmentServiceModel part(String date, String amount) {
        return new ExternalOrderInstallmentServiceModel(null, null, LocalDate.parse(date), new BigDecimal(amount),
                null, null, false);
    }

    private static void assertCode(Runnable call, HttpStatus status, String key) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(ForemenApiException.class, e -> {
            assertThat(e.getStatus()).isEqualTo(status);
            assertThat(e.getMessage()).contains(key);
        });
    }

    @Test
    void plainDueDateKeepsTheStatus() {
        service.apply(ID, new Input(Mode.NONE, LocalDate.of(2026, 4, 1), null, null));
        assertThat(order.getPaymentDueDate()).isEqualTo(LocalDate.of(2026, 4, 1));
        assertThat(order.isPaymentDeferred()).isFalse();
        assertThat(order.getStatus()).isEqualTo(ExternalOrderStatus.SENT_FOR_PAYMENT);
        verify(sync, never()).syncAll(anyList());
        verify(orderService).saveAuditWithSnapshot("{}", order, "UPDATE");
    }

    @Test
    void plainDueDateMayBeSetOnADraft() {
        order.setStatus(ExternalOrderStatus.DRAFT);
        service.apply(ID, new Input(Mode.NONE, LocalDate.of(2026, 4, 1), null, null));
        assertThat(order.getPaymentDueDate()).isEqualTo(LocalDate.of(2026, 4, 1));
        assertThat(order.getStatus()).isEqualTo(ExternalOrderStatus.DRAFT);
    }

    @Test
    void deferralByDaysCountsFromTheInvoiceDateAndSchedulesThePayment() {
        ProcurementDocumentEntity doc = new ProcurementDocumentEntity();
        doc.setInvoiceDate(LocalDate.of(2026, 3, 1));
        ExternalOrderDocumentEntity link = new ExternalOrderDocumentEntity();
        link.setProcurementDocument(doc);
        when(documentDao.findByExternalOrderId(ID)).thenReturn(List.of(link));

        service.apply(ID, new Input(Mode.DEFERRAL, null, 30, null));

        assertThat(order.getPaymentDueDate()).isEqualTo(LocalDate.of(2026, 3, 31));
        assertThat(order.getPaymentDeferralDays()).isEqualTo(30);
        assertThat(order.isPaymentDeferred()).isTrue();
        assertThat(order.getStatus()).isEqualTo(ExternalOrderStatus.PAYMENT_SCHEDULED);
        verify(sync).syncAll(List.of(21L));
        verify(installmentDao).deleteByExternalOrderId(ID);
    }

    @Test
    void deferralByDaysWithoutAnInvoiceCountsFromToday() {
        service.apply(ID, new Input(Mode.DEFERRAL, null, 14, null));
        assertThat(order.getPaymentDueDate()).isEqualTo(TODAY.plusDays(14));
    }

    @Test
    void deferralByDateStoresNoDays() {
        service.apply(ID, new Input(Mode.DEFERRAL, LocalDate.of(2026, 5, 5), 14, null));
        assertThat(order.getPaymentDueDate()).isEqualTo(LocalDate.of(2026, 5, 5));
        assertThat(order.getPaymentDeferralDays()).isNull();
        assertThat(order.getStatus()).isEqualTo(ExternalOrderStatus.PAYMENT_SCHEDULED);
    }

    @Test
    void installmentsAreValidatedAgainstTheTotalAndStoredInDateOrder() {
        service.apply(ID, new Input(Mode.INSTALLMENTS, null, null,
                List.of(part("2026-05-01", "60.00"), part("2026-04-01", "40.00"))));

        ArgumentCaptor<ExternalOrderInstallmentEntity> saved = ArgumentCaptor.forClass(ExternalOrderInstallmentEntity.class);
        verify(installmentDao, times(2)).save(saved.capture());
        assertThat(saved.getAllValues()).extracting(ExternalOrderInstallmentEntity::getSeq).containsExactly(1, 2);
        assertThat(saved.getAllValues()).extracting(ExternalOrderInstallmentEntity::getDueDate)
                .containsExactly(LocalDate.of(2026, 4, 1), LocalDate.of(2026, 5, 1));
        assertThat(order.getPaymentDueDate()).isEqualTo(LocalDate.of(2026, 5, 1));
        assertThat(order.getStatus()).isEqualTo(ExternalOrderStatus.PAYMENT_SCHEDULED);
    }

    @Test
    void installmentsNotMatchingTheTotalAreRefusedAndNothingChanges() {
        assertCode(() -> service.apply(ID, new Input(Mode.INSTALLMENTS, null, null,
                        List.of(part("2026-04-01", "40.00"), part("2026-05-01", "59.99")))),
                HttpStatus.BAD_REQUEST, ExternalOrderSchedule.INSTALLMENTS_SUM);
        assertThat(order.getStatus()).isEqualTo(ExternalOrderStatus.SENT_FOR_PAYMENT);
        verify(installmentDao, never()).save(any());
    }

    @Test
    void clearingTheScheduleReturnsTheOrderToSent() {
        order.setStatus(ExternalOrderStatus.PAYMENT_SCHEDULED);
        order.setPaymentDeferred(true);
        order.setPaymentDeferralDays(30);
        service.apply(ID, new Input(Mode.NONE, null, null, null));
        assertThat(order.getStatus()).isEqualTo(ExternalOrderStatus.SENT_FOR_PAYMENT);
        assertThat(order.isPaymentDeferred()).isFalse();
        assertThat(order.getPaymentDeferralDays()).isNull();
        verify(installmentDao).deleteByExternalOrderId(ID);
        verify(sync).syncAll(List.of(21L));
    }

    @Test
    void deferralNeedsASentOrderAndPaidOrCancelledOrdersAreLocked() {
        order.setStatus(ExternalOrderStatus.DRAFT);
        assertCode(() -> service.apply(ID, new Input(Mode.DEFERRAL, null, 10, null)),
                HttpStatus.CONFLICT, ExternalOrderPaymentScheduleService.NOT_SENT);
        order.setStatus(ExternalOrderStatus.PAID);
        assertCode(() -> service.apply(ID, new Input(Mode.NONE, TODAY, null, null)),
                HttpStatus.CONFLICT, ExternalOrderPaymentScheduleService.LOCKED);
        order.setStatus(ExternalOrderStatus.CANCELLED);
        assertCode(() -> service.apply(ID, new Input(Mode.NONE, TODAY, null, null)),
                HttpStatus.CONFLICT, ExternalOrderPaymentScheduleService.LOCKED);
    }
}
