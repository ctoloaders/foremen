package com.foremen.service.document.check;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.dao.DocumentContentCheckDao;
import com.foremen.dao.DocumentMediaDao;
import com.foremen.dao.model.ContentCheckMethod;
import com.foremen.dao.model.ContentCheckVerdict;
import com.foremen.dao.model.DocumentContentCheckEntity;
import com.foremen.dao.model.DocumentVersionEntity;
import com.foremen.dao.model.SignableDocumentEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.document.DocumentNotificationEvent;
import com.foremen.service.document.DocumentVersionService;
import com.foremen.service.image.ImageStorage;

/**
 * FOR-05-08 Round 11 item 6: checks that an uploaded signed file is the same version as the one the
 * signer downloaded (the latest stored version).
 *
 * <p>Hybrid: an equal checksum is a MATCH with no further work; two PDFs with embedded text are
 * compared by word coverage without a model; everything else (a scan, a PDF without text, a text
 * result that is not clear) goes to the model through {@link ContentComparer}. A failed or disabled
 * model gives UNCERTAIN and never blocks.
 *
 * <p>A MISMATCH warns the document owner by notification and lets the upload through, unless
 * {@code foremen.signing.content-check.block-on-mismatch} is {@code true}, which rejects the upload
 * with 409 {@code error.document.content.mismatch}.
 */
@Service
public class DocumentContentCheckService {

    static final String CONTENT_MISMATCH_MESSAGE = "error.document.content.mismatch";
    /** Word coverage at or above this is a MATCH without the model. */
    static final double MATCH_COVERAGE = 0.97;
    /** Word coverage below this, with the model unavailable, is a MISMATCH. */
    static final double MISMATCH_COVERAGE = 0.80;
    /** Fewer words than this means the PDF has no usable text layer (a scan). */
    static final int MIN_TEXT_WORDS = 20;

    private static final Logger LOG = LoggerFactory.getLogger(DocumentContentCheckService.class);

    private final DocumentVersionService versionService;
    private final ImageStorage objectStorage;
    private final ContentComparer comparer;
    private final ContentCheckSettings settings;
    private final DocumentContentCheckDao checkDao;
    private final DocumentMediaDao mediaDao;
    private final ApplicationEventPublisher eventPublisher;

    public DocumentContentCheckService(DocumentVersionService versionService, ImageStorage objectStorage,
                                       ContentComparer comparer, ContentCheckSettings settings,
                                       DocumentContentCheckDao checkDao, DocumentMediaDao mediaDao,
                                       ApplicationEventPublisher eventPublisher) {
        this.mediaDao = mediaDao;
        this.versionService = versionService;
        this.objectStorage = objectStorage;
        this.comparer = comparer;
        this.settings = settings;
        this.checkDao = checkDao;
        this.eventPublisher = eventPublisher;
    }

    /** The result of one comparison, before it is stored. */
    public record Outcome(ContentCheckVerdict verdict, ContentCheckMethod method, String differences,
                          String model) {
        public boolean mismatch() {
            return verdict == ContentCheckVerdict.MISMATCH;
        }
    }

    /** Stored check, as the UI reads it. */
    public record CheckDto(Long id, Long mediaId, ContentCheckVerdict verdict, ContentCheckMethod method,
                           String differences, String model, LocalDateTime checkedAt) {
    }

    /**
     * Compares {@code upload} with the latest version of {@code doc}. Does not store anything.
     * Returns {@code null} when the check is switched off.
     */
    @Transactional
    public Outcome compare(SignableDocumentEntity doc, byte[] upload, String uploadMime) {
        if (!settings.enabled()) {
            return null;
        }
        Optional<DocumentVersionEntity> previous = versionService.latest(doc);
        if (previous.isEmpty() || upload == null || upload.length == 0 || !objectStorage.isConfigured()) {
            return new Outcome(ContentCheckVerdict.UNCERTAIN, ContentCheckMethod.NONE, null, null);
        }
        byte[] before;
        try {
            before = objectStorage.readObject(previous.get().getStorageUri());
        } catch (RuntimeException e) {
            LOG.warn("Content check of document {}: previous version unreadable", doc.getId());
            return new Outcome(ContentCheckVerdict.UNCERTAIN, ContentCheckMethod.NONE, null, null);
        }
        return compareBytes(before, previous.get().getContentType(), upload, uploadMime);
    }

    /** The comparison itself, on bytes; package-visible for tests. */
    Outcome compareBytes(byte[] before, String beforeMime, byte[] upload, String uploadMime) {
        if (DocumentVersionService.sha256Hex(before).equals(DocumentVersionService.sha256Hex(upload))) {
            return new Outcome(ContentCheckVerdict.MATCH, ContentCheckMethod.CHECKSUM, null, null);
        }
        Double coverage = null;
        if (isPdf(beforeMime) && isPdf(uploadMime)) {
            String textBefore = extractText(before);
            String textUpload = extractText(upload);
            if (TextCoverage.wordCount(textBefore) >= MIN_TEXT_WORDS
                    && TextCoverage.wordCount(textUpload) >= MIN_TEXT_WORDS) {
                coverage = TextCoverage.coverage(textBefore, textUpload);
                if (coverage >= MATCH_COVERAGE) {
                    return new Outcome(ContentCheckVerdict.MATCH, ContentCheckMethod.TEXT, null, null);
                }
            }
        }
        if (settings.aiEnabled() && comparer.available()) {
            try {
                ContentComparer.Answer answer = comparer.compare(before, mimeOrPdf(beforeMime), upload,
                        mimeOrPdf(uploadMime));
                return new Outcome(answer.verdict(), ContentCheckMethod.AI, answer.differences(),
                        answer.model());
            } catch (RuntimeException e) {
                LOG.warn("Content check model call failed: {}", e.getClass().getSimpleName());
                return new Outcome(ContentCheckVerdict.UNCERTAIN, ContentCheckMethod.NONE, null, null);
            }
        }
        if (coverage != null && coverage < MISMATCH_COVERAGE) {
            return new Outcome(ContentCheckVerdict.MISMATCH, ContentCheckMethod.TEXT,
                    "Only " + Math.round(coverage * 100) + "% of the words of the previous version are in the file.",
                    null);
        }
        return new Outcome(ContentCheckVerdict.UNCERTAIN, ContentCheckMethod.NONE, null, null);
    }

    /** Rejects the upload when the outcome is a MISMATCH and the block switch is on. */
    public void assertNotBlocked(Outcome outcome) {
        if (outcome != null && outcome.mismatch() && settings.blockOnMismatch()) {
            throw new ForemenApiException(HttpStatus.CONFLICT, CONTENT_MISMATCH_MESSAGE);
        }
    }

    /**
     * Stores the outcome for an uploaded file and, on a MISMATCH that did not block, warns the
     * document owner.
     */
    @Transactional
    public DocumentContentCheckEntity record(SignableDocumentEntity doc, Long mediaId,
                                             Outcome outcome) {
        if (outcome == null) {
            return null;
        }
        DocumentContentCheckEntity row = new DocumentContentCheckEntity();
        row.setDocument(doc);
        row.setMedia(mediaId == null ? null : mediaDao.findById(mediaId).orElse(null));
        row.setVerdict(outcome.verdict());
        row.setMethod(outcome.method());
        row.setDifferences(outcome.differences());
        row.setModel(outcome.model());
        row.setCheckedAt(LocalDateTime.now());
        DocumentContentCheckEntity saved = checkDao.save(row);
        if (outcome.mismatch()) {
            Long ownerId = doc.getCreatedByUser() == null ? null : doc.getCreatedByUser().getId();
            if (ownerId != null) {
                eventPublisher.publishEvent(new DocumentNotificationEvent(
                        DocumentNotificationEvent.Trigger.DOCUMENT_CONTENT_MISMATCH, doc.getId(),
                        doc.getProject() == null ? null : doc.getProject().getId(),
                        doc.getDocumentType() == null ? null : doc.getDocumentType().getCode(),
                        doc.getTitle(), List.of(ownerId)));
            }
        }
        return saved;
    }

    /** The stored checks of a document, newest first. */
    @Transactional(readOnly = true)
    public List<CheckDto> list(Long documentId) {
        return checkDao.findByDocumentIdOrderByIdDesc(documentId).stream()
                .map(c -> new CheckDto(c.getId(), c.getMedia() == null ? null : c.getMedia().getId(),
                        c.getVerdict(), c.getMethod(), c.getDifferences(), c.getModel(), c.getCheckedAt()))
                .toList();
    }

    private static boolean isPdf(String mime) {
        return mime != null && mime.toLowerCase().contains("pdf");
    }

    private static String mimeOrPdf(String mime) {
        return mime == null || mime.isBlank() ? "application/pdf" : mime;
    }

    private static String extractText(byte[] pdf) {
        try (PDDocument document = PDDocument.load(pdf)) {
            return new PDFTextStripper().getText(document);
        } catch (Exception e) {
            return "";
        }
    }
}
