package com.foremen.service.gdriveimport.writer;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.GdriveImportSectionDao;
import com.foremen.dao.ProcurementDocumentDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.UnplannedExpenseCategoryDao;
import com.foremen.dao.UserDao;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.ProcurementDocumentEntity;
import com.foremen.service.ProcurementDocumentService;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.parse.ParseModel.MaterialRow;
import com.foremen.service.gdriveimport.report.ImportReportBuilder;
import com.foremen.service.gdriveimport.section.DeletePlan;
import com.foremen.service.gdriveimport.section.ImportTagger;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionProgress;
import com.foremen.service.gdriveimport.section.UnitOutcome;

/** FOR-05-04c task 10.8 (Requirements 12.1, 13.2, 16.1, 17.2, 17.3) - delete and natural-key skip of the materials writer. */
class MaterialsSectionWriterTest {

    private static final LocalDateTime FINISHED = LocalDateTime.of(2026, 1, 10, 12, 0);

    private final ProcurementDocumentDao documentDao = mock(ProcurementDocumentDao.class);
    private final ProcurementDocumentService documentService = mock(ProcurementDocumentService.class);
    private final GdriveImportJobDao jobDao = mock(GdriveImportJobDao.class);
    private final PlatformTransactionManager txm = mock(PlatformTransactionManager.class);
    private final MaterialsSectionWriter writer = new MaterialsSectionWriter(documentDao, mock(ProjectDao.class),
            mock(UserDao.class), mock(UnplannedExpenseCategoryDao.class), documentService, jobDao,
            mock(GdriveImportSectionDao.class), mock(DriveFileCopier.class), mock(GdriveImportProperties.class),
            txm);

    private final SectionContext ctx = new SectionContext(7L, 1L, 2L, null, null,
            new SectionProgress(s -> { }, 20), new ImportReportBuilder(), () -> false);

    MaterialsSectionWriterTest() {
        when(txm.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        GdriveImportJobEntity job = mock(GdriveImportJobEntity.class);
        when(job.getFinishedAt()).thenReturn(FINISHED);
        when(jobDao.findById(7L)).thenReturn(Optional.of(job));
    }

    private static ProcurementDocumentEntity doc(long id, LocalDateTime updated) {
        ProcurementDocumentEntity d = new ProcurementDocumentEntity();
        d.setId(id);
        d.setImportJobId(7L);
        d.setImportSectionCode("MATERIALS");
        d.setUpdatedDate(updated);
        return d;
    }

    @Test
    void deleteRemovesUneditedTaggedDocumentsAndKeepsEditedOnes() {
        ProcurementDocumentEntity unedited = doc(1, FINISHED.minusMinutes(1));
        ProcurementDocumentEntity edited = doc(2, FINISHED.plusMinutes(5));
        when(documentDao.findAll(any(Specification.class))).thenReturn(List.of(unedited, edited));

        DeletePlan plan = writer.delete(ctx);

        assertEquals(1, plan.toDelete());
        assertEquals(1, plan.kept());
        assertEquals(DeletePlan.EDITED_AFTER_IMPORT, plan.keptRecords().get(0).code());
        assertEquals(2L, plan.keptRecords().get(0).params().get("id"));
        assertEquals(UnitOutcome.SUCCEEDED, plan.deleteUnit().apply(0));
        verify(documentService).deleteUnchecked(1L);
        verify(documentService, never()).deleteUnchecked(2L);
    }

    @Test
    void writeUnitSkipsRowWhoseNaturalKeyExists() {
        LocalDate date = LocalDate.of(2026, 1, 5);
        ProcurementDocumentEntity existing = new ProcurementDocumentEntity();
        existing.setSupplierName("Leroy Merlin");
        existing.setInvoiceDate(date);
        existing.setDocumentTotal(new BigDecimal("123.40"));
        var line = new com.foremen.dao.model.ProcurementLineEntity();
        line.setRawName("Farba");
        existing.getLines().add(line);
        MaterialRow row = new MaterialRow(date, "leroy merlin", "farba", new BigDecimal("123.4"), null, null, null,
                null, null, null, 9);
        var item = new MaterialsSectionWriter.Item("CONSTRUCTION", "Mat. budowlane", row, null, null, false);
        var plan = new MaterialsSectionWriter.Plan(List.of(item), new ConcurrentHashMap<>(),
                new ConcurrentHashMap<>(), new AtomicInteger(), new AtomicInteger(), 0, new AtomicInteger(), 0,
                new NaturalKeyIndexes.Materials(List.of(existing), date), new AtomicInteger());

        assertEquals(UnitOutcome.SKIPPED, writer.writeUnit(ctx, plan, 0));
        assertEquals(1, plan.alreadyPresent().get());
        assertEquals(1, ctx.report().build().lists().get("alreadyPresent").size());
        verify(documentDao, never()).save(any());
    }

    @Test
    void createdDocumentsAreTaggedWithTheMaterialsSection() {
        ProcurementDocumentEntity d = new ProcurementDocumentEntity();
        ImportTagger.tag(d, 7L, GdriveImportSectionCode.MATERIALS);
        assertEquals("MATERIALS", d.getImportSectionCode());
        assertEquals(7L, d.getImportJobId());
    }
}
