package com.foremen.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpStatus;

import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.ProcurementDocumentDao;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.GdriveImportStatus;
import com.foremen.dao.model.ProcessingStatus;
import com.foremen.dao.model.ProcurementDocumentEntity;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.gdriveimport.DriveClient;
import com.foremen.service.gdriveimport.DriveFileCopy;
import com.foremen.service.gdriveimport.GdriveImportLockGuard;
import com.foremen.service.gdriveimport.ImportContext;
import com.foremen.service.gdriveimport.StubDriveClient;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel;
import com.foremen.service.gdriveimport.parse.ParseModel.MaterialRow;
import com.foremen.service.gdriveimport.parse.ParseResult;
import com.foremen.service.gdriveimport.report.ImportReport;
import com.foremen.service.gdriveimport.report.ImportReportBuilder;
import com.foremen.service.gdriveimport.report.ReportCodes;
import com.foremen.service.gdriveimport.section.ParseCache;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionProgress;
import com.foremen.service.gdriveimport.section.SectionWriter;
import com.foremen.service.gdriveimport.section.UnitOutcome;
import com.foremen.service.gdriveimport.writer.DriveFileCopier;
import com.foremen.service.gdriveimport.writer.MaterialsSectionWriter;

/**
 * FOR-05-04b task 4.9 - the MATERIALS section writer against the real schema with a counting
 * {@link StubDriveClient}: a Drive file shared by two rows is downloaded once and referenced by both documents,
 * a failed copy keeps the link in the note, a foreign host is ignored, a row without a date takes the project
 * start, and the sums are compared with the sheet totals.
 *
 * <p>Repeatability: generator strategy - every test creates its own project and job; Drive file ids carry the
 * per-instance run id.
 *
 * <p>Validates: Requirements 11.1, 11.2, 11.3, 11.4, 11.5, 11.6, 11.7, 21.1
 */
@Import(GdriveMaterialsWriterIT.DriveConfig.class)
class GdriveMaterialsWriterIT extends RoomsAutoimportItBase {

    static final Map<String, AtomicInteger> DOWNLOADS = new ConcurrentHashMap<>();
    static final Set<String> FORBIDDEN = ConcurrentHashMap.newKeySet();

    @TestConfiguration(proxyBeanMethods = false)
    static class DriveConfig {
        @Bean
        @Primary
        DriveClient countingDriveClient() {
            return new StubDriveClient() {
                @Override
                public DriveFileCopy copyForPurchase(String fileId) {
                    DOWNLOADS.computeIfAbsent(fileId, k -> new AtomicInteger()).incrementAndGet();
                    if (FORBIDDEN.contains(fileId)) {
                        throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, "error.gdrive.forbidden");
                    }
                    return super.copyForPurchase(fileId);
                }
            };
        }
    }

    private static final LocalDate PROJECT_START = LocalDate.of(2025, 11, 6);

    @Autowired private GdriveImportJobDao jobDao;
    @Autowired private GdriveImportLockGuard lockGuard;
    @Autowired private MaterialsSectionWriter writer;
    @Autowired private ProcurementDocumentDao documentDao;
    @Autowired private DriveFileCopier copier;

    private record Run(long projectId, long jobId, ImportReportBuilder report, SectionContext ctx) {
    }

    private Run start(ParseResult result) {
        long projectId = createProject("gdrive-4.9");
        tx().executeWithoutResult(s -> {
            ProjectEntity p = projectDao.findById(projectId).orElseThrow();
            p.setStartDate(PROJECT_START);
            projectDao.save(p);
        });
        long jobId = tx().execute(s -> {
            GdriveImportJobEntity job = new GdriveImportJobEntity();
            job.setProjectId(projectId);
            job.setCreatedById(user("ADMIN").getId());
            job.setFileId("file-" + runId + "-" + projectId);
            job.setFileName("materials.xlsx");
            job.setStatus(GdriveImportStatus.RUNNING);
            return jobDao.save(job).getId();
        });
        ImportReportBuilder report = new ImportReportBuilder();
        SectionContext ctx = new SectionContext(jobId, projectId, user("ADMIN").getId(), null,
                new ParseCache(g -> result), new SectionProgress(s -> { }, 20), report, () -> false);
        return new Run(projectId, jobId, report, ctx);
    }

    private List<UnitOutcome> runSection(Run run, List<SectionWriter.Checkpoint> checkpoints) {
        List<UnitOutcome> outcomes = new ArrayList<>();
        try (GdriveImportLockGuard.Scope ignored = lockGuard.bypass(new ImportContext(run.jobId(), run.projectId()))) {
            MaterialsSectionWriter.Plan plan = writer.parse(run.ctx());
            int total = writer.total(plan);
            for (int i = 0; i < total; i++) {
                outcomes.add(writer.writeUnit(run.ctx(), plan, i));
            }
            checkpoints.addAll(writer.checkpoints(run.ctx(), plan));
        }
        return outcomes;
    }

    private static MaterialRow row(LocalDate date, String shop, String description, String gross, String net,
                                   String saleGross, String link, String comment, int rowNo) {
        return new MaterialRow(date, shop, description, gross == null ? null : new BigDecimal(gross), null,
                net == null ? null : new BigDecimal(net), null, saleGross == null ? null : new BigDecimal(saleGross),
                link, comment, rowNo);
    }

    private static ParseResult materials(String constructionTotal, String finishingTotal,
                                         List<MaterialRow> construction, List<MaterialRow> finishing) {
        ParseModel.MaterialsData data = new ParseModel.MaterialsData(List.of(
                new ParseModel.MaterialsSheet("CONSTRUCTION", "Mat. budowlane",
                        constructionTotal == null ? null : new BigDecimal(constructionTotal), null, construction),
                new ParseModel.MaterialsSheet("FINISHING", "Mat. wykończeniowe",
                        finishingTotal == null ? null : new BigDecimal(finishingTotal), null, finishing)));
        return new ParseResult(ParseGroup.MATERIALS, 1, true, data, List.of());
    }

    private static String driveLink(String id) {
        return "https://drive.google.com/file/d/" + id + "/view?usp=sharing";
    }

    private String fileId(String letter) {
        return letter + runId + "ABCDEFGHIJKLMNOPQ";
    }

    private List<ProcurementDocumentEntity> documents(long projectId) {
        List<Long> ids = jdbc.queryForList("SELECT id FROM procurement_documents WHERE project_id = ? ORDER BY id",
                Long.class, projectId);
        return tx().execute(s -> {
            List<ProcurementDocumentEntity> sorted = new ArrayList<>();
            documentDao.findAllById(ids).forEach(d -> {
                d.getLines().size();
                if (d.getExpenseCategory() != null) {
                    d.getExpenseCategory().getCode();
                }
                sorted.add(d);
            });
            sorted.sort(java.util.Comparator.comparing(ProcurementDocumentEntity::getId));
            return sorted;
        });
    }

    private static SectionWriter.Checkpoint checkpoint(List<SectionWriter.Checkpoint> cps, String code) {
        return cps.stream().filter(c -> c.code().equals(code)).findFirst().orElseThrow();
    }

    @Test
    void sharedDriveFileIsDownloadedOnceAndEveryRowBecomesOnePurchase() {
        String shared = fileId("S");
        String viaComment = fileId("C");
        String forbidden = fileId("F");
        FORBIDDEN.add(forbidden);
        LocalDate d1 = LocalDate.of(2025, 11, 10);
        List<MaterialRow> construction = List.of(
                row(d1, "Castorama", "Cement", "100.00", "81.30", "120.00", driveLink(shared), null, 5),
                row(d1, "Castorama", "Piasek", "50.00", "40.65", null, driveLink(shared), null, 6),
                row(d1, "Leroy", "Folia", "25.50", null, null, null,
                        "paragon " + driveLink(viaComment) + ".", 7),
                row(d1, "OBI", "Gwoździe", "10.00", null, null, driveLink(forbidden), null, 8),
                row(d1, "Skip", "Zero amount", "0", null, null, null, null, 9),
                row(d1, "Skip", "No amount", null, null, null, null, null, 10));
        List<MaterialRow> finishing = List.of(
                row(null, "Nomi", "Kontener", "30.00", null, null, null, null, 4),
                row(d1, "Allegro", "Farba", "20.00", null, null, "https://evil.example.com/file/d/"
                        + fileId("E") + "/view", null, 5));
        Run run = start(materials("185.50", "50.00", construction, finishing));

        List<SectionWriter.Checkpoint> cps = new ArrayList<>();
        List<UnitOutcome> outcomes = runSection(run, cps);

        // one document per row with an amount: 6 rows, 2 skipped
        assertThat(outcomes).containsExactly(UnitOutcome.SUCCEEDED, UnitOutcome.SUCCEEDED, UnitOutcome.SUCCEEDED,
                UnitOutcome.WARNED, UnitOutcome.WARNED, UnitOutcome.WARNED);
        List<ProcurementDocumentEntity> docs = documents(run.projectId());
        assertThat(docs).hasSize(6);

        // shared file: one download, the same stored object on both documents, under the job's prefix
        assertThat(DOWNLOADS.get(shared).get()).isEqualTo(1);
        assertThat(DOWNLOADS.get(viaComment).get()).isEqualTo(1);
        ProcurementDocumentEntity cement = docs.get(0);
        ProcurementDocumentEntity sand = docs.get(1);
        assertThat(cement.getRawObjectKey()).isNotNull()
                .startsWith("procurement/imported/" + run.jobId() + "/").isEqualTo(sand.getRawObjectKey());
        assertThat(storage.contains(cement.getRawObjectKey())).isTrue();
        assertThat(docs.get(2).getRawObjectKey()).isNotNull().isNotEqualTo(cement.getRawObjectKey());

        // R11.2 / R11.6: document, line, flags, category, date
        assertThat(cement.isImported()).isTrue();
        assertThat(cement.getStatus()).isEqualTo(ProcessingStatus.PARSED);
        assertThat(cement.getSupplierName()).isEqualTo("Castorama");
        assertThat(cement.getDocumentTotal()).isEqualByComparingTo("100.00");
        assertThat(cement.getInvoiceDate()).isEqualTo(LocalDate.of(2025, 11, 10));
        assertThat(cement.getExpenseCategory().getCode()).isEqualTo(MaterialsSectionWriter.CATEGORY_CONSTRUCTION);
        assertThat(cement.getNote()).isNull();
        assertThat(cement.getLines()).hasSize(1);
        assertThat(cement.getLines().get(0).getRawName()).isEqualTo("Cement");
        assertThat(cement.getLines().get(0).getQuantity()).isEqualByComparingTo("1");
        assertThat(cement.getLines().get(0).getUnitPrice()).isEqualByComparingTo("100.00");
        assertThat(cement.getLines().get(0).getLineTotal()).isEqualByComparingTo("100.00");
        assertThat(cement.getLines().get(0).getClientSaleGross()).isEqualByComparingTo("120.00");
        assertThat(cement.getLines().get(0).getReceiptVatPercent()).isEqualByComparingTo("23.00");

        // R11.5: failed copy keeps the link in the note, the purchase exists without a file
        ProcurementDocumentEntity nails = docs.get(3);
        assertThat(nails.getRawObjectKey()).isNull();
        assertThat(nails.getNote()).isEqualTo(driveLink(forbidden));
        assertThat(nails.getDocumentTotal()).isEqualByComparingTo("10.00");

        // finishing sheet: date fallback to the project start, rejected link ignored (never fetched)
        ProcurementDocumentEntity container = docs.get(4);
        assertThat(container.getExpenseCategory().getCode()).isEqualTo(MaterialsSectionWriter.CATEGORY_FINISHING);
        assertThat(container.getInvoiceDate()).isEqualTo(PROJECT_START);
        assertThat(container.getRawObjectKey()).isNull();
        assertThat(docs.get(5).getRawObjectKey()).isNull();
        assertThat(docs.get(5).getNote()).isNull();
        assertThat(DOWNLOADS).doesNotContainKey(fileId("E"));

        ImportReport report = run.report().build();
        assertThat(report.lists().get(ReportCodes.PURCHASE_WITHOUT_DATE)).hasSize(1);
        assertThat(report.lists().get(ReportCodes.PURCHASE_LINK_REJECTED)).hasSize(1);
        assertThat(report.lists().get(ReportCodes.PURCHASE_FILE_COPY_FAILED)).hasSize(1);
        assertThat(report.lists().get(ReportCodes.PURCHASE_FILE_COPY_FAILED).get(0).get("row")).isEqualTo(8);

        // checkpoints: files copied 3 of 4 links with a Drive id, sums equal the sheet totals
        assertThat(checkpoint(cps, "purchasesCreated").passed()).isEqualTo(6);
        assertThat(checkpoint(cps, "filesCopied").passed()).isEqualTo(3);
        assertThat(checkpoint(cps, "filesCopied").total()).isEqualTo(4);
        assertThat(checkpoint(cps, "linksRejected").passed()).isEqualTo(1);
        SectionWriter.Checkpoint total = checkpoint(cps, "totalMatchesSheet");
        assertThat(total.result()).isEqualTo("PASSED");
        assertThat((BigDecimal) total.params().get("expected")).isEqualByComparingTo("235.50");
        assertThat((BigDecimal) total.params().get("actual")).isEqualByComparingTo("235.50");
        assertThat(checkpoint(cps, "datesPresent").passed()).isEqualTo(5);
        assertThat(checkpoint(cps, "datesPresent").total()).isEqualTo(6);
    }

    @Test
    void sumDifferenceToTheSheetTotalFailsTheMoneyCheck() {
        List<MaterialRow> construction = List.of(
                row(LocalDate.of(2025, 11, 10), "Castorama", "Cement", "100.00", null, null, null, null, 5));
        Run run = start(materials("150.00", null, construction, List.of()));

        List<SectionWriter.Checkpoint> cps = new ArrayList<>();
        runSection(run, cps);

        SectionWriter.Checkpoint total = checkpoint(cps, "totalMatchesSheet");
        assertThat(total.result()).isEqualTo("FAILED");
        assertThat((BigDecimal) total.params().get("expected")).isEqualByComparingTo("150.00");
        assertThat((BigDecimal) total.params().get("actual")).isEqualByComparingTo("100.00");
        assertThat(checkpoint(cps, "filesCopied").result()).isEqualTo("SKIPPED");
        assertThat(copier).isNotNull();
    }
}
