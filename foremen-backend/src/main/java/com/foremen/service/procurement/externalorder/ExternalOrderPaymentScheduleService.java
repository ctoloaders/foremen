package com.foremen.service.procurement.externalorder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.dao.ExternalOrderDocumentDao;
import com.foremen.dao.ExternalOrderInstallmentDao;
import com.foremen.dao.ExternalOrderLineDao;
import com.foremen.dao.model.ExternalOrderDocumentEntity;
import com.foremen.dao.model.ExternalOrderEntity;
import com.foremen.dao.model.ExternalOrderInstallmentEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.model.ExternalOrderInstallmentServiceModel;
import com.foremen.service.model.ExternalOrderServiceExtendedModel;
import com.foremen.service.model.mapper.ExternalOrderServiceMapper;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

/**
 * FOR-11-03 bug-report R6 #7, #8: the payment due date, the deferral and the installment plan of an external
 * order ({@code PUT /api/external-orders/{id}/payment-schedule}).
 *
 * <ul>
 *   <li>{@link Mode#NONE}: a plain due date (or none). Allowed in {@code DRAFT}, {@code SENT_FOR_PAYMENT} and
 *       {@code PAYMENT_SCHEDULED}; a scheduled order goes back to {@code SENT_FOR_PAYMENT} and loses its plan.</li>
 *   <li>{@link Mode#DEFERRAL}: a picked date or a number of days counted from the invoice date of the first
 *       linked document (today when there is none). The order moves to {@code PAYMENT_SCHEDULED}.</li>
 *   <li>{@link Mode#INSTALLMENTS}: a list of amounts with dates whose sum equals the payable gross. The due date
 *       becomes the last installment date; the order moves to {@code PAYMENT_SCHEDULED}.</li>
 * </ul>
 * Deferral and installments need a sent order ({@code SENT_FOR_PAYMENT} or {@code PAYMENT_SCHEDULED}): in a draft
 * the lines and therefore the total still change. {@code PAID} and {@code CANCELLED} orders are locked (409).
 * The order is paid by the ledger as before (R16); the parts only show which installment the payments cover.
 */
@Service
public class ExternalOrderPaymentScheduleService {

    public static final String LOCKED = "error.externalOrder.schedule.locked";
    public static final String NOT_SENT = "error.externalOrder.schedule.notSent";

    /** What the buyer or the financier chose. */
    public enum Mode { NONE, DEFERRAL, INSTALLMENTS }

    /**
     * Request of {@link #apply}.
     *
     * @param paymentDueDate the picked due date (NONE, DEFERRAL)
     * @param deferralDays   the deferral in days, used when no date was picked (DEFERRAL)
     * @param installments   the parts (INSTALLMENTS); only {@code dueDate} and {@code amount} are read
     */
    public record Input(Mode mode, LocalDate paymentDueDate, Integer deferralDays,
                        List<ExternalOrderInstallmentServiceModel> installments) {
    }

    private final EntityManager entityManager;
    private final ExternalOrderLineDao lineDao;
    private final ExternalOrderDocumentDao documentDao;
    private final ExternalOrderInstallmentDao installmentDao;
    private final ExternalOrderService orderService;
    private final ExternalOrderPaymentService paymentService;
    private final PositionOrderSyncService syncService;
    private final ExternalOrderServiceMapper mapper;

    public ExternalOrderPaymentScheduleService(EntityManager entityManager, ExternalOrderLineDao lineDao,
                                               ExternalOrderDocumentDao documentDao,
                                               ExternalOrderInstallmentDao installmentDao,
                                               ExternalOrderService orderService,
                                               ExternalOrderPaymentService paymentService,
                                               PositionOrderSyncService syncService,
                                               ExternalOrderServiceMapper mapper) {
        this.entityManager = entityManager;
        this.lineDao = lineDao;
        this.documentDao = documentDao;
        this.installmentDao = installmentDao;
        this.orderService = orderService;
        this.paymentService = paymentService;
        this.syncService = syncService;
        this.mapper = mapper;
    }

    @Transactional
    public ExternalOrderServiceExtendedModel apply(Long id, Input input) {
        orderService.assertProjectAccess(id);
        ExternalOrderEntity order = entityManager.find(ExternalOrderEntity.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (order == null) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, ExternalOrderService.ENTITY_NOT_FOUND, id);
        }
        ExternalOrderStatus status = order.getStatus();
        if (status != ExternalOrderStatus.DRAFT && !status.isAwaitingPayment()) {
            throw new ForemenApiException(HttpStatus.CONFLICT, LOCKED);
        }
        Mode mode = input == null || input.mode() == null ? Mode.NONE : input.mode();
        if (mode != Mode.NONE && !status.isAwaitingPayment()) {
            throw new ForemenApiException(HttpStatus.CONFLICT, NOT_SENT);
        }
        String before = orderService.serializeEntity(order);
        switch (mode) {
            case NONE -> {
                order.setPaymentDueDate(input == null ? null : input.paymentDueDate());
                order.setPaymentDeferralDays(null);
                order.setPaymentDeferred(false);
                installmentDao.deleteByExternalOrderId(id);
            }
            case DEFERRAL -> {
                LocalDate due = ExternalOrderSchedule.resolveDueDate(input.paymentDueDate(), input.deferralDays(),
                        baseDate(id));
                order.setPaymentDueDate(due);
                order.setPaymentDeferralDays(input.paymentDueDate() == null ? input.deferralDays() : null);
                order.setPaymentDeferred(true);
                installmentDao.deleteByExternalOrderId(id);
            }
            case INSTALLMENTS -> {
                BigDecimal payable = ExternalOrderPaymentService.payableGross(order, lineDao.findByExternalOrderId(id));
                List<ExternalOrderInstallmentServiceModel> parts =
                        ExternalOrderSchedule.validateInstallments(input.installments(), payable);
                installmentDao.deleteByExternalOrderId(id);
                entityManager.flush();
                int seq = 1;
                for (ExternalOrderInstallmentServiceModel p : parts) {
                    ExternalOrderInstallmentEntity e = new ExternalOrderInstallmentEntity();
                    e.setExternalOrder(order);
                    e.setSeq(seq++);
                    e.setDueDate(p.dueDate());
                    e.setAmount(p.amount());
                    installmentDao.save(e);
                }
                order.setPaymentDueDate(parts.get(parts.size() - 1).dueDate());
                order.setPaymentDeferralDays(null);
                order.setPaymentDeferred(true);
            }
        }
        ExternalOrderStatus target = status == ExternalOrderStatus.DRAFT ? status
                : ExternalOrderPaymentService.awaitingStatus(order);
        boolean statusChanged = !Objects.equals(target, status);
        if (statusChanged) {
            ExternalOrderStatusMachine.requireTransition(status, target);
            order.setStatus(target);
        }
        entityManager.flush();
        if (statusChanged) {
            syncService.syncAll(ExternalOrderPaymentService.positionIds(lineDao.findByExternalOrderId(id)));
        }
        orderService.saveAuditWithSnapshot(before, order, "UPDATE");
        return mapper.toServiceExtendedModel(order);
    }

    /** The deferral days count from the invoice date of the first linked document, else from today. */
    private LocalDate baseDate(Long orderId) {
        for (ExternalOrderDocumentEntity d : documentDao.findByExternalOrderId(orderId)) {
            if (d.getProcurementDocument() != null && d.getProcurementDocument().getInvoiceDate() != null) {
                return d.getProcurementDocument().getInvoiceDate();
            }
        }
        return paymentService.today();
    }
}
