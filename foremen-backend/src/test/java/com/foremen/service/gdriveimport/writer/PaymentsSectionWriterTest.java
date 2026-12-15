package com.foremen.service.gdriveimport.writer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.GdriveImportSectionDao;
import com.foremen.dao.PaymentScheduleDao;
import com.foremen.dao.PaymentTrancheDao;
import com.foremen.dao.PaymentTransactionDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.PaymentScheduleEntity;
import com.foremen.dao.model.PaymentTrancheEntity;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.parse.ParseModel.Payment;
import com.foremen.service.gdriveimport.parse.ParseModel.PaymentAmounts;
import com.foremen.service.gdriveimport.report.ImportReportBuilder;
import com.foremen.service.gdriveimport.section.DeletePlan;
import com.foremen.service.gdriveimport.section.ImportTagger;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionProgress;
import com.foremen.service.gdriveimport.section.UnitOutcome;
import com.foremen.service.payment.ManualSchedulerService;
import com.foremen.service.payment.PaymentScheduleService;
import com.foremen.service.payment.ReconciliationService;

import jakarta.persistence.EntityManager;

/** FOR-05-04c task 10.9 (Requirements 12.1, 13.2, 16.1, 17.2, 17.3) - delete and natural-key skip of the payments writer. */
class PaymentsSectionWriterTest {

    private static final LocalDateTime FINISHED = LocalDateTime.of(2026, 1, 10, 12, 0);

    private final PaymentScheduleService scheduleService = mock(PaymentScheduleService.class);
    private final ManualSchedulerService manualScheduler = mock(ManualSchedulerService.class);
    private final PaymentScheduleDao scheduleDao = mock(PaymentScheduleDao.class);
    private final PaymentTrancheDao trancheDao = mock(PaymentTrancheDao.class);
    private final PaymentTransactionDao transactionDao = mock(PaymentTransactionDao.class);
    private final GdriveImportJobDao jobDao = mock(GdriveImportJobDao.class);
    private final PlatformTransactionManager txm = mock(PlatformTransactionManager.class);
    private final PaymentsSectionWriter writer = new PaymentsSectionWriter(scheduleService, manualScheduler,
            mock(ReconciliationService.class), mock(ProjectDao.class), mock(GdriveImportProperties.class),
            scheduleDao, trancheDao, transactionDao, jobDao, mock(GdriveImportSectionDao.class),
            mock(EntityManager.class), activeResolver(), txm);
    private final SectionContext ctx = new SectionContext(7L, 1L, 2L, null, null,
            new SectionProgress(s -> { }, 20), new ImportReportBuilder(), () -> false);

    private static com.foremen.service.gdriveimport.status.ImportProjectStatusResolver activeResolver() {
        var resolver = mock(com.foremen.service.gdriveimport.status.ImportProjectStatusResolver.class);
        org.mockito.Mockito.when(resolver.forJob(org.mockito.ArgumentMatchers.any(Long.class)))
                .thenReturn(com.foremen.service.gdriveimport.status.ImportProjectStatus.ACTIVE);
        return resolver;
    }

    PaymentsSectionWriterTest() {
        when(txm.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        GdriveImportJobEntity job = mock(GdriveImportJobEntity.class);
        when(job.getFinishedAt()).thenReturn(FINISHED);
        when(jobDao.findById(7L)).thenReturn(Optional.of(job));
    }

    private static PaymentTrancheEntity tranche(long id, PaymentScheduleEntity schedule, LocalDateTime updated) {
        PaymentTrancheEntity t = new PaymentTrancheEntity();
        t.setId(id);
        t.setSchedule(schedule);
        t.setImportJobId(7L);
        t.setImportSectionCode("PAYMENTS");
        t.setUpdatedDate(updated);
        t.getPayment().setUpdatedDate(updated);
        return t;
    }

    @Test
    void deleteRemovesUneditedTaggedTranchesAndKeepsEditedOnes() {
        PaymentScheduleEntity schedule = new PaymentScheduleEntity();
        schedule.setId(5L);
        PaymentTrancheEntity unedited = tranche(1, schedule, FINISHED.minusMinutes(1));
        PaymentTrancheEntity edited = tranche(2, schedule, FINISHED.plusMinutes(5));
        PaymentTrancheEntity untagged = tranche(3, schedule, FINISHED.minusMinutes(1));
        untagged.setImportJobId(null);
        untagged.setImportSectionCode(null);
        schedule.getTranches().addAll(List.of(unedited, edited, untagged));
        when(scheduleDao.findByProjectId(1L)).thenReturn(Optional.of(schedule));
        when(trancheDao.findByScheduleIdOrderBySeqNoAsc(5L)).thenReturn(List.of(unedited, edited, untagged));
        when(trancheDao.findById(1L)).thenReturn(Optional.of(unedited));
        when(transactionDao.findByScheduleIdOrderByIdAsc(5L)).thenReturn(List.of());

        DeletePlan plan = writer.delete(ctx);

        assertEquals(1, plan.toDelete());
        assertEquals(1, plan.kept());
        assertEquals(DeletePlan.EDITED_AFTER_IMPORT, plan.keptRecords().get(0).code());
        assertEquals(2L, plan.keptRecords().get(0).params().get("id"));
        assertEquals(UnitOutcome.SUCCEEDED, plan.deleteUnit().apply(0));
        assertTrue(!schedule.getTranches().contains(unedited));
        assertTrue(schedule.getTranches().contains(edited));
        verify(scheduleService).publishForImport(5L);
        verify(trancheDao, never()).findById(2L);
    }

    @Test
    void writeUnitSkipsRowWhoseTrancheLabelExists() {
        Payment row = new Payment("Zaliczka 1",
                new PaymentAmounts(null, null, null, null, new BigDecimal("1000")),
                Boolean.FALSE, LocalDate.of(2026, 1, 5), null, null, 4);
        var item = new PaymentsSectionWriter.Item(row, null, new BigDecimal("1000.00"), LocalDate.of(2026, 1, 5),
                false, false, PaymentsSectionWriter.note(row));
        var plan = new PaymentsSectionWriter.Plan(List.of(item), null, BigDecimal.ZERO, new AtomicReference<>(),
                new PaymentsSectionWriter.Stats(), new NaturalKeyIndexes.Payments(List.of("zaliczka 1")));

        assertEquals(UnitOutcome.SKIPPED, writer.writeUnit(ctx, plan, 0));
        assertEquals(1, plan.stats().alreadyPresent.get());
        assertEquals(1, ctx.report().build().lists().get("alreadyPresent").size());
        verify(manualScheduler, never()).addTrancheForImport(any(), any(), any(), any());
        verify(scheduleService, never()).createForImport(any(), any());
    }

    @Test
    void trancheAndPaymentRowAreTaggedWithThePaymentsSection() {
        PaymentTrancheEntity t = new PaymentTrancheEntity();
        ImportTagger.tag(t, 7L, GdriveImportSectionCode.PAYMENTS);
        ImportTagger.tag(t.getPayment(), 7L, GdriveImportSectionCode.PAYMENTS);
        assertEquals("PAYMENTS", t.getImportSectionCode());
        assertEquals(7L, t.getPayment().getImportJobId());
    }
}
