package com.foremen.service.procurement.externalorder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;

import com.foremen.dao.BankTransactionLinkDao;
import com.foremen.dao.ExternalOrderDocumentDao;
import com.foremen.dao.ExternalOrderLineDao;
import com.foremen.dao.model.BankTransactionEntity;
import com.foremen.dao.model.ExternalOrderEntity;
import com.foremen.dao.model.ExternalOrderLineEntity;
import com.foremen.dao.model.LinkKind;
import com.foremen.dao.model.MaterialSellerEntity;
import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.PurchasePositionEntity;
import com.foremen.dao.model.SystemSource;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.bank.cash.CashLedgerService;
import com.foremen.service.model.mapper.ExternalOrderServiceMapper;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

/**
 * FOR-11-03 bug-report R6 #9: "paid in cash" takes a cash register from the dictionary and books a SYSTEM cash
 * expense (EXTERNAL_ORDER_CASH, source id = order id) linked EXTERNAL_ORDER_PAYMENT, like the proforma cash payment;
 * unmark voids the entry.
 */
class ExternalOrderCashPaymentTest {

    private static final Long ID = 9L;
    private static final Long REGISTER = 77L;

    private final EntityManager em = mock(EntityManager.class);
    private final ExternalOrderLineDao lineDao = mock(ExternalOrderLineDao.class);
    private final ExternalOrderDocumentDao documentDao = mock(ExternalOrderDocumentDao.class);
    private final BankTransactionLinkDao linkDao = mock(BankTransactionLinkDao.class);
    private final ExternalOrderService orderService = mock(ExternalOrderService.class);
    private final ExternalOrderPaymentService payment = mock(ExternalOrderPaymentService.class);
    private final PositionOrderSyncService sync = mock(PositionOrderSyncService.class);
    private final ExternalOrderServiceMapper mapper = mock(ExternalOrderServiceMapper.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final CashLedgerService cashLedger = mock(CashLedgerService.class);
    private final ExternalOrderLifecycleService service = new ExternalOrderLifecycleService(
            em, lineDao, documentDao, linkDao, orderService, payment, sync, mapper, events);

    private ExternalOrderEntity order;
    private PurchasePositionEntity position;

    @BeforeEach
    void setUp() {
        service.setCashLedger(cashLedger);
        ProjectEntity project = new ProjectEntity();
        project.setId(3L);
        MaterialSellerEntity seller = new MaterialSellerEntity();
        seller.setNamePL("Hurtownia");
        order = new ExternalOrderEntity();
        order.setId(ID);
        order.setProject(project);
        order.setSeller(seller);
        order.setDeliveryCostNet(BigDecimal.ZERO);
        order.setReferenceNumber("FV-1");
        order.setStatus(ExternalOrderStatus.SENT_FOR_PAYMENT);
        position = new PurchasePositionEntity();
        position.setId(21L);
        position.setStatus(PositionStatus.ORDERED);
        ExternalOrderLineEntity line = new ExternalOrderLineEntity();
        line.setPosition(position);
        line.setQuantity(new BigDecimal("2"));
        line.setUnitPurchaseNet(new BigDecimal("50.00"));
        when(em.find(ExternalOrderEntity.class, ID, LockModeType.PESSIMISTIC_WRITE)).thenReturn(order);
        when(lineDao.findByExternalOrderId(ID)).thenReturn(List.of(line)); // payable gross 100.00
        when(linkDao.sumAmountByExternalOrderId(ID)).thenReturn(BigDecimal.ZERO);
        when(orderService.serializeEntity(any())).thenReturn("{}");
        when(payment.today()).thenReturn(LocalDate.of(2026, 3, 10));
    }

    private static void assertCode(Runnable call, HttpStatus status, String key) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(ForemenApiException.class, e -> {
            assertThat(e.getStatus()).isEqualTo(status);
            assertThat(e.getMessage()).contains(key);
        });
    }

    @Test
    void cashPaymentBooksAnEntryOnTheChosenRegisterLinkedToTheOrder() {
        service.markPaidInCash(ID, LocalDate.of(2026, 3, 9), null, REGISTER, null);

        ArgumentCaptor<CashLedgerService.SystemEntry> entry = ArgumentCaptor.forClass(CashLedgerService.SystemEntry.class);
        verify(cashLedger).recordSystemEntry(entry.capture());
        CashLedgerService.SystemEntry e = entry.getValue();
        assertThat(e.source()).isEqualTo(SystemSource.EXTERNAL_ORDER_CASH);
        assertThat(e.sourceId()).isEqualTo(ID);
        assertThat(e.accountId()).isEqualTo(REGISTER);
        assertThat(e.amount()).isEqualByComparingTo("100.00"); // default: the amount still to pay
        assertThat(e.date()).isEqualTo(LocalDate.of(2026, 3, 9));
        assertThat(e.counterparty()).isEqualTo("Hurtownia");
        assertThat(e.title()).isEqualTo("FV-1");
        assertThat(e.link().kind()).isEqualTo(LinkKind.EXTERNAL_ORDER_PAYMENT);
        assertThat(e.link().externalOrderId()).isEqualTo(ID);
        assertThat(e.link().amount()).isEqualByComparingTo("100.00");
        // The ledger rule decides the paid state; the hand mark is not used.
        verify(payment).reevaluate(ID);
        assertThat(order.getPaidSource()).isNull();
    }

    @Test
    void partialCashIsAllowedUpToTheRemainder() {
        when(linkDao.sumAmountByExternalOrderId(ID)).thenReturn(new BigDecimal("30.00"));
        service.markPaidInCash(ID, null, "kasa", REGISTER, new BigDecimal("70.00"));
        ArgumentCaptor<CashLedgerService.SystemEntry> entry = ArgumentCaptor.forClass(CashLedgerService.SystemEntry.class);
        verify(cashLedger).recordSystemEntry(entry.capture());
        assertThat(entry.getValue().amount()).isEqualByComparingTo("70.00");
        assertThat(entry.getValue().title()).isEqualTo("kasa");

        assertCode(() -> service.markPaidInCash(ID, null, null, REGISTER, new BigDecimal("70.01")),
                HttpStatus.BAD_REQUEST, ExternalOrderLifecycleService.MARK_PAID_CASH_AMOUNT_INVALID);
        assertCode(() -> service.markPaidInCash(ID, null, null, REGISTER, BigDecimal.ZERO),
                HttpStatus.BAD_REQUEST, ExternalOrderLifecycleService.MARK_PAID_CASH_AMOUNT_INVALID);
    }

    @Test
    void cashPaymentNeedsARegisterAnAwaitingOrderAndNoFutureDate() {
        assertCode(() -> service.markPaidInCash(ID, null, null, null, null),
                HttpStatus.BAD_REQUEST, ExternalOrderLifecycleService.MARK_PAID_CASH_ACCOUNT_REQUIRED);
        assertCode(() -> service.markPaidInCash(ID, LocalDate.of(2026, 3, 11), null, REGISTER, null),
                HttpStatus.BAD_REQUEST, ExternalOrderLifecycleService.MARK_PAID_DATE_FUTURE);
        order.setStatus(ExternalOrderStatus.DRAFT);
        assertCode(() -> service.markPaidInCash(ID, null, null, REGISTER, null),
                HttpStatus.CONFLICT, ExternalOrderStatusMachine.NOT_ALLOWED);
        verify(cashLedger, never()).recordSystemEntry(any());
    }

    @Test
    void cashPaymentWorksOnAScheduledOrder() {
        order.setStatus(ExternalOrderStatus.PAYMENT_SCHEDULED);
        service.markPaidInCash(ID, null, null, REGISTER, new BigDecimal("40.00"));
        verify(cashLedger).recordSystemEntry(any());
    }

    @Test
    void unmarkVoidsTheCashEntryAndTheLedgerRuleRevertsTheOrder() {
        order.setStatus(ExternalOrderStatus.PAID);
        order.setPaidSource(PaidSource.LEDGER);
        when(cashLedger.findSystemEntry(SystemSource.EXTERNAL_ORDER_CASH, ID))
                .thenReturn(Optional.of(new BankTransactionEntity()));
        doAnswer(inv -> {
            order.setStatus(ExternalOrderStatus.SENT_FOR_PAYMENT);
            order.setPaidSource(null);
            return null;
        }).when(payment).reevaluate(ID);

        service.unmarkPaid(ID);

        verify(cashLedger).deleteSystemEntry(SystemSource.EXTERNAL_ORDER_CASH, ID);
        assertThat(order.getStatus()).isEqualTo(ExternalOrderStatus.SENT_FOR_PAYMENT);
    }

    @Test
    void unmarkOfACashPaymentIsRefusedWhileInDelivery() {
        order.setStatus(ExternalOrderStatus.PAID);
        order.setPaidSource(PaidSource.LEDGER);
        position.setStatus(PositionStatus.IN_DELIVERY);
        when(cashLedger.findSystemEntry(SystemSource.EXTERNAL_ORDER_CASH, ID))
                .thenReturn(Optional.of(new BankTransactionEntity()));
        assertCode(() -> service.unmarkPaid(ID), HttpStatus.CONFLICT,
                ExternalOrderLifecycleService.UNMARK_POSITIONS_IN_DELIVERY);
        verify(cashLedger, never()).deleteSystemEntry(any(), any());
    }

    @Test
    void unmarkReturnsAScheduledOrderToScheduled() {
        order.setStatus(ExternalOrderStatus.PAID);
        order.setPaidSource(PaidSource.FINANCIER);
        order.setPaymentDeferred(true);
        when(cashLedger.findSystemEntry(SystemSource.EXTERNAL_ORDER_CASH, ID)).thenReturn(Optional.empty());
        service.unmarkPaid(ID);
        assertThat(order.getStatus()).isEqualTo(ExternalOrderStatus.PAYMENT_SCHEDULED);
    }
}
