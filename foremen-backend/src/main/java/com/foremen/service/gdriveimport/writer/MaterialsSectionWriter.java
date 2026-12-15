package com.foremen.service.gdriveimport.writer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import com.foremen.service.gdriveimport.validate.Tolerances;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.GdriveImportSectionDao;
import com.foremen.dao.ProcurementDocumentDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.UnplannedExpenseCategoryDao;
import com.foremen.dao.UserDao;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.GdriveImportMode;
import com.foremen.dao.model.MatchStatus;
import com.foremen.dao.model.MatchTier;
import com.foremen.dao.model.ProcessingStatus;
import com.foremen.dao.model.ProcurementDocumentEntity;
import com.foremen.dao.model.ProcurementLineEntity;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.UnplannedExpenseCategoryEntity;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel.MaterialRow;
import com.foremen.service.gdriveimport.parse.ParseModel.MaterialsData;
import com.foremen.service.gdriveimport.parse.ParseModel.MaterialsSheet;
import com.foremen.service.ProcurementDocumentService;
import com.foremen.service.gdriveimport.report.ReportCodes;
import com.foremen.service.gdriveimport.section.DeletePlan;
import com.foremen.service.gdriveimport.section.DeletePlan.KeptRecord;
import com.foremen.service.gdriveimport.section.EditedAfterImportPartitioner;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionFailedException;
import com.foremen.service.gdriveimport.section.SectionWriter;
import com.foremen.service.gdriveimport.section.UnitOutcome;

/**
 * FOR-05-04b task 4.9 (Requirements 11.1 to 11.7, 21.1) - the {@code MATERIALS} section. One unit per data row
 * of {@code Mat. budowlane} / {@code Mat. wykończeniowe} with a gross purchase amount above zero (headers,
 * sums, empty and VAT-template rows were already dropped by the parser or by the amount test). A unit creates
 * one procurement document with one line, flagged {@code imported}, stored in the final {@code PARSED} state
 * and never queued for OCR.
 *
 * <p>The document holds the supplier ({@code Sklep / Magazyn}), the date ({@code Data}; the project start with
 * a {@code purchaseWithoutDate} warning when empty), the gross amount as total, a line with quantity 1, the
 * client sale gross, and the expense category of the sheet. A Drive link goes through {@link DriveFileCopier}:
 * a copied file becomes the document's source; a failed copy keeps the original link in the document note and
 * adds {@code purchaseFileCopyFailed}; a link on another host is ignored with {@code purchaseLinkRejected}.
 *
 * <p>The writer saves through the DAOs inside the import's own scope, so the project lock of the import
 * (which refuses manual writes over HTTP) does not apply to it.
 */
@Component
public class MaterialsSectionWriter implements SectionWriter<MaterialsSectionWriter.Plan> {

    public static final String CHECKPOINT_PURCHASES = "purchasesCreated";
    public static final String CHECKPOINT_FILES = "filesCopied";
    public static final String CHECKPOINT_LINKS_REJECTED = "linksRejected";
    public static final String CHECKPOINT_TOTAL = "totalMatchesSheet";
    public static final String CHECKPOINT_DATES = "datesPresent";

    /** Expense category codes of the two sheets. */
    public static final String CATEGORY_CONSTRUCTION = "materials_construction";
    public static final String CATEGORY_FINISHING = "materials_finishing";

    /** Counter code of the secondary progress counter (files copied of files to copy). */
    public static final String SECONDARY_FILES = "filesCopied";

    /** Report code of a row skipped because the natural key already exists (Requirement 17.2). */
    public static final String ALREADY_PRESENT = "alreadyPresent";
    /** Entity type of a kept purchase document in the delete report. */
    public static final String ENTITY_TYPE = "PROCUREMENT_DOCUMENT";

    static final String NO_FILE_MIME = "application/octet-stream";
    private static final Pattern URL = Pattern.compile("https?://[^\\s<>\"']+", Pattern.CASE_INSENSITIVE);
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final BigDecimal MAX_PERCENT = new BigDecimal("9999.99");

    /**
     * One purchase row to write.
     *
     * @param kind     {@code CONSTRUCTION} or {@code FINISHING}
     * @param sheet    sheet name
     * @param row      the parsed row
     * @param link     the link found in the link or comment cell, or {@code null}
     * @param fileId   Drive file id of an accepted link, or {@code null}
     * @param rejected the link is on another host or has no recognizable file id
     */
    public record Item(String kind, String sheet, MaterialRow row, String link, String fileId, boolean rejected) {
    }

    /**
     * @param items         purchase rows in sheet order
     * @param expected      declared gross total per sheet kind (only sheets that declare one)
     * @param created       gross total of the documents actually saved, per sheet kind
     * @param createdCount  documents saved
     * @param datedCount    saved documents whose row had a date
     * @param filesToCopy   rows with an accepted Drive link
     * @param filesCopied   rows whose file was copied
     * @param rejectedLinks rows with a rejected link
     * @param existing      FOR-05-04c (Requirement 17.3): purchases the project already holds, by (supplier, date,
     *                      gross total, description); {@code null} unless the section's mode is
     *                      {@code IMPORT_AND_ADD}
     * @param alreadyPresent rows skipped because their natural key already exists
     */
    public record Plan(List<Item> items, Map<String, BigDecimal> expected, Map<String, BigDecimal> created,
                       AtomicInteger createdCount, AtomicInteger datedCount, int filesToCopy,
                       AtomicInteger filesCopied, int rejectedLinks,
                       NaturalKeyIndex<MaterialRow> existing, AtomicInteger alreadyPresent) {
    }

    private final ProcurementDocumentDao documentDao;
    private final ProjectDao projectDao;
    private final UserDao userDao;
    private final UnplannedExpenseCategoryDao categoryDao;
    private final ProcurementDocumentService documentService;
    private final GdriveImportJobDao jobDao;
    private final GdriveImportSectionDao sectionDao;
    private final DriveFileCopier copier;
    private final GdriveImportProperties properties;
    private final TransactionTemplate tx;
    private final Map<String, Long> categoryIds = new ConcurrentHashMap<>();

    public MaterialsSectionWriter(ProcurementDocumentDao documentDao, ProjectDao projectDao, UserDao userDao,
                                  UnplannedExpenseCategoryDao categoryDao, ProcurementDocumentService documentService,
                                  GdriveImportJobDao jobDao, GdriveImportSectionDao sectionDao,
                                  DriveFileCopier copier, GdriveImportProperties properties,
                                  PlatformTransactionManager transactionManager) {
        this.documentService = documentService;
        this.jobDao = jobDao;
        this.sectionDao = sectionDao;
        this.documentDao = documentDao;
        this.projectDao = projectDao;
        this.userDao = userDao;
        this.categoryDao = categoryDao;
        this.copier = copier;
        this.properties = properties;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Override
    public GdriveImportSectionCode code() {
        return GdriveImportSectionCode.MATERIALS;
    }

    @Override
    public Plan parse(SectionContext context) {
        var result = context.parseOwn(ParseGroup.MATERIALS);
        if (result == null || !result.ok() || result.data() == null) {
            throw new SectionFailedException("error.gdriveImport.parseFailed");
        }
        MaterialsData data = result.dataAs(MaterialsData.class);
        List<Item> items = new ArrayList<>();
        Map<String, BigDecimal> expected = new LinkedHashMap<>();
        int files = 0;
        int rejected = 0;
        for (MaterialsSheet sheet : data.sheets()) {
            String kind = kindOf(sheet);
            BigDecimal declared = declaredTotal(sheet);
            if (declared != null) {
                expected.merge(kind, declared, BigDecimal::add);
            }
            for (MaterialRow row : sheet.rows()) {
                if (row.purchaseGross() == null || row.purchaseGross().signum() <= 0) {
                    continue;
                }
                String link = linkOf(row);
                String fileId = null;
                boolean rejectedLink = false;
                if (link != null) {
                    fileId = DriveFileCopier.extractFileId(link).orElse(null);
                    if (fileId == null) {
                        rejectedLink = true;
                        rejected++;
                        context.report().entry(ReportCodes.PURCHASE_LINK_REJECTED, sheet.sheet(), rowOf(row),
                                Map.of("host", hostOf(link)));
                    } else {
                        files++;
                    }
                }
                items.add(new Item(kind, sheet.sheet(), row, link, fileId, rejectedLink));
            }
        }
        context.progress().secondary(SECONDARY_FILES, 0, files);
        NaturalKeyIndex<MaterialRow> existing = null;
        if (effectiveMode(context) == GdriveImportMode.IMPORT_AND_ADD) {
            existing = tx.execute(status -> {
                LocalDate start = projectDao.findById(context.projectId()).map(ProjectEntity::getStartDate)
                        .orElse(null);
                return NaturalKeyIndexes.Materials.load(documentDao, context.projectId(),
                        start != null ? start : LocalDate.now());
            });
        }
        return new Plan(List.copyOf(items), expected, new ConcurrentHashMap<>(), new AtomicInteger(),
                new AtomicInteger(), files, new AtomicInteger(), rejected, existing, new AtomicInteger());
    }

    /**
     * FOR-05-04c (Requirements 12.1, 13.2, 16.1): purchase documents tagged {@code MATERIALS} are split by
     * {@link EditedAfterImportPartitioner}; the unedited ones are deleted one per unit through
     * {@link ProcurementDocumentService#deleteUnchecked} (line cascade, audit row, stored-file cleanup), the
     * edited ones are kept and listed. The unchecked variant is used because the import runs without a request
     * user whose project access the checked variant would test.
     */
    @Override
    public DeletePlan delete(SectionContext context) {
        Map<Long, LocalDateTime> finished = new HashMap<>();
        EditedAfterImportPartitioner.Partition<ProcurementDocumentEntity> parts = tx.execute(status -> {
            List<ProcurementDocumentEntity> tagged = documentDao.findAll((root, query, cb) ->
                    cb.and(cb.equal(root.get("project").get("id"), context.projectId()),
                            cb.equal(root.get("importSectionCode"), code().name()),
                            cb.isNotNull(root.get("importJobId"))));
            return EditedAfterImportPartitioner.partition(tagged, ProcurementDocumentEntity::getImportJobId,
                    ProcurementDocumentEntity::getUpdatedDate,
                    jobId -> finished.computeIfAbsent(jobId, id -> jobDao.findById(id)
                            .map(GdriveImportJobEntity::getFinishedAt).orElse(null)));
        });
        List<Long> ids = parts.toDelete().stream().map(ProcurementDocumentEntity::getId).toList();
        List<KeptRecord> kept = parts.kept().stream()
                .map(d -> KeptRecord.editedAfterImport(ENTITY_TYPE, d.getId())).toList();
        return DeletePlan.of(ids.size(), kept, i -> {
            documentService.deleteUnchecked(ids.get(i));
            return UnitOutcome.SUCCEEDED;
        });
    }

    /** The section's effective mode: its {@code mode_override}, else the job's mode, else the initial import. */
    private GdriveImportMode effectiveMode(SectionContext context) {
        if (context.jobId() == null) {
            return GdriveImportMode.INITIAL_IMPORT;
        }
        GdriveImportMode jobMode = jobDao.findById(context.jobId()).map(j -> j.effectiveMode())
                .orElse(GdriveImportMode.INITIAL_IMPORT);
        return sectionDao.findByJobIdAndCode(context.jobId(), code().name())
                .map(s -> s.effectiveMode(jobMode)).orElse(jobMode);
    }

    @Override
    public int total(Plan parsed) {
        return parsed.items().size();
    }

    @Override
    public UnitOutcome writeUnit(SectionContext context, Plan plan, int index) {
        Item item = plan.items().get(index);
        MaterialRow row = item.row();
        if (plan.existing() != null && plan.existing().exists(row)) {
            plan.alreadyPresent().incrementAndGet();
            if (ReportCodes.isKnown(ALREADY_PRESENT)) {
                Map<String, Object> params = new LinkedHashMap<>();
                if (row.shop() != null) {
                    params.put("shop", row.shop());
                }
                params.put("gross", row.purchaseGross());
                context.report().entry(ALREADY_PRESENT, item.sheet(), rowOf(row), params);
            }
            return UnitOutcome.SKIPPED;
        }
        boolean warned = item.rejected();

        DriveFileCopier.Copy copy = null;
        if (item.fileId() != null) {
            copy = copier.copy(context.jobId(), item.fileId());
            if (copy.ok()) {
                context.progress().secondary(SECONDARY_FILES, plan.filesCopied().incrementAndGet(), plan.filesToCopy());
            } else {
                warned = true;
                context.report().entry(ReportCodes.PURCHASE_FILE_COPY_FAILED, item.sheet(), rowOf(row),
                        Map.of("reason", String.valueOf(copy.failureCode()), "link", item.link()));
                context.progress().secondary(SECONDARY_FILES, plan.filesCopied().get(), plan.filesToCopy());
            }
        }
        Long categoryId = categoryId(item.kind());
        DriveFileCopier.Copy file = copy;
        Boolean noDate = tx.execute(status -> save(context, item, file, categoryId));
        if (Boolean.TRUE.equals(noDate)) {
            warned = true;
            Map<String, Object> params = new LinkedHashMap<>();
            if (row.shop() != null) {
                params.put("shop", row.shop());
            }
            context.report().entry(ReportCodes.PURCHASE_WITHOUT_DATE, item.sheet(), rowOf(row), params);
        } else {
            plan.datedCount().incrementAndGet();
        }
        plan.created().merge(item.kind(), row.purchaseGross(), BigDecimal::add);
        plan.createdCount().incrementAndGet();
        return warned ? UnitOutcome.WARNED : UnitOutcome.SUCCEEDED;
    }

    /** Saves the document and its line; returns {@code true} when the row had no date. */
    private Boolean save(SectionContext context, Item item, DriveFileCopier.Copy copy, Long categoryId) {
        MaterialRow row = item.row();
        ProjectEntity project = projectDao.findById(context.projectId()).orElseThrow();
        boolean noDate = row.date() == null;
        LocalDate date = noDate
                ? (project.getStartDate() != null ? project.getStartDate() : LocalDate.now())
                : row.date();
        boolean hasFile = copy != null && copy.ok();

        ProcurementDocumentEntity doc = new ProcurementDocumentEntity();
        doc.setProject(project);
        doc.setExpenseCategory(categoryDao.findById(categoryId).orElseThrow());
        doc.setImported(true);
        // Tagged before the save: the document is new, so its insert carries the insert-only provenance columns.
        tag(doc, context);
        doc.setUploadedBy(userDao.findById(context.userId()).orElseThrow());
        doc.setRawObjectKey(hasFile ? copy.objectKey() : null);
        doc.setProcessedObjectKey(hasFile ? copy.objectKey() : null);
        doc.setSourceMimeType(hasFile ? copy.mimeType() : NO_FILE_MIME);
        doc.setSupplierName(blankToNull(row.shop()));
        doc.setDocumentTotal(row.purchaseGross());
        doc.setInvoiceDate(date);
        doc.setStatus(ProcessingStatus.PARSED);
        OffsetDateTime at = date.atStartOfDay(ZoneId.systemDefault()).toOffsetDateTime();
        doc.setUploadedAt(at);
        doc.setParsedAt(at);
        if (item.fileId() != null && !hasFile) {
            doc.setNote(item.link());
        }

        ProcurementLineEntity line = new ProcurementLineEntity();
        line.setDocument(doc);
        line.setLineNo(1);
        line.setRawName(lineName(row));
        line.setQuantity(BigDecimal.ONE);
        line.setUnitPrice(row.purchaseGross());
        line.setLineTotal(row.purchaseGross());
        line.setMatchTier(MatchTier.NONE);
        line.setMatchStatus(MatchStatus.UNMATCHED);
        line.setReceiptVatPercent(vatPercent(row));
        line.setClientSaleGross(row.saleGross());
        doc.getLines().add(line);
        documentDao.save(doc);
        return noDate;
    }

    @Override
    public List<Checkpoint> checkpoints(SectionContext context, Plan plan) {
        copier.release(context.jobId());
        List<Checkpoint> out = new ArrayList<>();
        int expectedRows = plan.items().size() - plan.alreadyPresent().get();
        int created = plan.createdCount().get();
        out.add(new Checkpoint(CHECKPOINT_PURCHASES, created >= expectedRows ? "PASSED" : "WARNED",
                created, expectedRows, Map.of()));
        int copied = plan.filesCopied().get();
        out.add(plan.filesToCopy() == 0
                ? new Checkpoint(CHECKPOINT_FILES, "SKIPPED", 0, 0, Map.of())
                : new Checkpoint(CHECKPOINT_FILES, copied >= plan.filesToCopy() ? "PASSED" : "WARNED", copied,
                        plan.filesToCopy(), Map.of()));
        out.add(new Checkpoint(CHECKPOINT_LINKS_REJECTED, plan.rejectedLinks() == 0 ? "PASSED" : "WARNED",
                plan.rejectedLinks(), 1, Map.of("count", plan.rejectedLinks())));
        out.add(totalCheckpoint(plan));
        int dated = plan.datedCount().get();
        out.add(new Checkpoint(CHECKPOINT_DATES, dated >= created ? "PASSED" : "WARNED", dated, created, Map.of()));
        return out;
    }

    private Checkpoint totalCheckpoint(Plan plan) {
        if (plan.expected().isEmpty()) {
            return new Checkpoint(CHECKPOINT_TOTAL, "SKIPPED", 0, 0, Map.of());
        }
        BigDecimal expected = BigDecimal.ZERO;
        BigDecimal actual = BigDecimal.ZERO;
        Map<String, Object> params = new LinkedHashMap<>();
        for (Map.Entry<String, BigDecimal> e : plan.expected().entrySet()) {
            BigDecimal got = plan.created().getOrDefault(e.getKey(), BigDecimal.ZERO);
            expected = expected.add(e.getValue());
            actual = actual.add(got);
            params.put(e.getKey().toLowerCase() + "Expected", e.getValue());
            params.put(e.getKey().toLowerCase() + "Actual", got);
        }
        params.put("expected", expected);
        params.put("actual", actual);
        Tolerances.Band band = Tolerances.from(properties).band(actual.subtract(expected), Tolerances.Unit.MONEY);
        String result = switch (band) {
            case PASS -> "PASSED";
            case MINOR -> "WARNED";
            case MAJOR -> "FAILED";
        };
        return new Checkpoint(CHECKPOINT_TOTAL, result, band == Tolerances.Band.PASS ? 1 : 0, 1, params);
    }

    // ------------------------------------------------------------------ helpers

    private Long categoryId(String kind) {
        String code = "CONSTRUCTION".equals(kind) ? CATEGORY_CONSTRUCTION : CATEGORY_FINISHING;
        return categoryIds.computeIfAbsent(code, this::findOrCreateCategory);
    }

    private Long findOrCreateCategory(String code) {
        return tx.execute(status -> categoryDao.findByCode(code).orElseGet(() -> {
            UnplannedExpenseCategoryEntity c = new UnplannedExpenseCategoryEntity();
            c.setCode(code);
            boolean construction = CATEGORY_CONSTRUCTION.equals(code);
            c.setNameRU(construction ? "Строительные материалы" : "Отделочные материалы");
            c.setNamePL(construction ? "Materiały budowlane" : "Materiały wykończeniowe");
            c.setActive(true);
            return categoryDao.save(c);
        }).getId());
    }

    private static String kindOf(MaterialsSheet sheet) {
        return "FINISHING".equalsIgnoreCase(sheet.kind()) ? "FINISHING" : "CONSTRUCTION";
    }

    private static BigDecimal declaredTotal(MaterialsSheet sheet) {
        if (sheet.total() != null) {
            return sheet.total();
        }
        return sheet.totals() == null ? null : sheet.totals().purchaseGross();
    }

    /** The link cell, else the first URL inside the comment text. */
    static String linkOf(MaterialRow row) {
        if (row.link() != null && !row.link().isBlank()) {
            return row.link().strip();
        }
        if (row.comment() != null) {
            Matcher m = URL.matcher(row.comment());
            if (m.find()) {
                return m.group().replaceAll("[.,;:)\\]]+$", "");
            }
        }
        return null;
    }

    private static String hostOf(String link) {
        try {
            String host = java.net.URI.create(link.strip()).getHost();
            return host == null ? "" : host;
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    private static String lineName(MaterialRow row) {
        String d = blankToNull(row.description());
        if (d != null) {
            return d;
        }
        String s = blankToNull(row.shop());
        return s != null ? s : "-";
    }

    /** VAT percent of the purchase from gross and net; the {@code Zakup VAT} cell when it is a fraction. */
    static BigDecimal vatPercent(MaterialRow row) {
        BigDecimal gross = row.purchaseGross();
        BigDecimal net = row.net();
        BigDecimal percent = null;
        if (gross != null && net != null && net.signum() > 0 && gross.compareTo(net) >= 0) {
            percent = gross.subtract(net).multiply(HUNDRED).divide(net, 2, RoundingMode.HALF_UP);
        } else if (row.purchaseVat() != null && row.purchaseVat().signum() > 0
                && row.purchaseVat().compareTo(BigDecimal.ONE) <= 0) {
            percent = row.purchaseVat().multiply(HUNDRED).setScale(2, RoundingMode.HALF_UP);
        }
        return percent == null || percent.compareTo(MAX_PERCENT) > 0 ? null : percent;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static int rowOf(MaterialRow row) {
        return row.row() == null ? 0 : row.row();
    }
}
