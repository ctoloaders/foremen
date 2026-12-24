package com.foremen.service.document;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.foremen.dao.model.DocumentSignatureEntity;
import com.foremen.dao.model.DocumentStatus;
import com.foremen.dao.model.SignableDocumentEntity;
import com.foremen.dao.model.SignatureMethod;
import com.foremen.dao.model.SignatureStatus;
import com.foremen.service.document.pdf.InMemoryMultipartFile;
import com.foremen.service.document.pdf.PdfSignatureStamper;
import com.foremen.service.image.ImageStorage;

/**
 * FOR-05-08 bug-report Round 1 #1: keeps the "signed copy" of a signable document — the frozen PDF
 * with every SIGNED {@code TABLET_INITIALS} signature stamped into its party field
 * ({@link PdfSignatureStamper}).
 *
 * <p>The frozen PDF ({@code documentUri}) and its {@code contentHash} are the immutable signing
 * evidence and are never rewritten; the copy is a separate object ({@code signedCopyUri}) with a
 * fingerprint ({@code signedCopyKey}, the ids of the stamped signatures) so it is rebuilt only when
 * a new tablet signature arrives. Other methods are not stamped: a PRINT scan is the whole sheet and
 * an ONLINE / PODPIS_GOV_PL signature is a cryptographic seal.
 *
 * <p>Never throws: a stamping or storage failure is logged and the caller falls back to the last
 * signed copy or the original PDF, so it can never fail a signature.
 */
@Service
public class SignedCopyService {

    private static final Logger log = LoggerFactory.getLogger(SignedCopyService.class);
    private static final String STORAGE_NAMESPACE = "signable-documents";
    private static final String PDF_CONTENT_TYPE = "application/pdf";
    private static final String CLIENT_ROLE = "CLIENT";

    private final ImageStorage objectStorage;

    public SignedCopyService(ImageStorage objectStorage) {
        this.objectStorage = objectStorage;
    }

    /** Version chain (Round 11 item 5); optional so hand-built tests need no change. */
    private DocumentVersionService versionService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setVersionService(DocumentVersionService versionService) {
        this.versionService = versionService;
    }

    static PdfSignatureStamper.Placement placementOf(DocumentSignatureEntity s) {
        if (s.getPlacementPage() == null || s.getPlacementX() == null || s.getPlacementY() == null
                || s.getPlacementWidth() == null) {
            return null;
        }
        return new PdfSignatureStamper.Placement(s.getPlacementPage(), s.getPlacementX().doubleValue(),
                s.getPlacementY().doubleValue(), s.getPlacementWidth().doubleValue());
    }

    /**
     * Brings the document's signed copy up to date and returns its object key, or {@code null} when
     * the document has no tablet signature to show (or the copy could not be built). Mutates
     * {@code signedCopyUri} / {@code signedCopyKey} on the (managed) entity when it rebuilds.
     *
     * @param doc the document; must be past {@code DRAFT} to have a frozen PDF
     * @return the signed copy object key, or {@code null}
     */
    public String refresh(SignableDocumentEntity doc) {
        if (doc == null || doc.getStatus() == DocumentStatus.DRAFT
                || doc.getDocumentUri() == null || doc.getDocumentUri().isBlank()) {
            return null;
        }
        List<DocumentSignatureEntity> signatures = stampable(doc);
        if (signatures.isEmpty()) {
            return null;
        }
        String key = fingerprint(signatures);
        if (key.equals(doc.getSignedCopyKey()) && doc.getSignedCopyUri() != null) {
            return doc.getSignedCopyUri();
        }
        try {
            if (!objectStorage.isConfigured()) {
                return doc.getSignedCopyUri();
            }
            byte[] frozen = objectStorage.readObject(doc.getDocumentUri());
            List<PdfSignatureStamper.Stamp> stamps = new ArrayList<>();
            for (DocumentSignatureEntity s : signatures) {
                byte[] image = objectStorage.readObject(s.getEvidenceUri());
                stamps.add(new PdfSignatureStamper.Stamp(partyOf(s), image,
                        s.getSignedAt() != null ? s.getSignedAt().toLocalDate() : null, placementOf(s)));
            }
            byte[] stamped = PdfSignatureStamper.stamp(frozen, stamps);
            String uri = objectStorage.storeObject(new InMemoryMultipartFile("file",
                    "signed-document-" + doc.getId() + ".pdf", PDF_CONTENT_TYPE, stamped), STORAGE_NAMESPACE);
            doc.setSignedCopyUri(uri);
            doc.setSignedCopyKey(key);
            if (versionService != null) {
                // Round 11 item 5: each stamped copy is the next version in the chain.
                versionService.appendSigned(doc, signatures.get(signatures.size() - 1), uri, stamped,
                        "signed-document-" + doc.getId() + ".pdf", PDF_CONTENT_TYPE);
            }
            return uri;
        } catch (Exception ex) {
            log.warn("Signed copy of document {} could not be built (signatures {}): {}",
                    doc.getId(), key, ex.toString());
            return doc.getSignedCopyUri();
        }
    }

    /** SIGNED tablet signatures with stored evidence, in id order. */
    static List<DocumentSignatureEntity> stampable(SignableDocumentEntity doc) {
        if (doc.getSignatures() == null) {
            return List.of();
        }
        return doc.getSignatures().stream()
                .filter(Objects::nonNull)
                .filter(s -> s.getStatus() == SignatureStatus.SIGNED)
                .filter(s -> s.getMethod() == SignatureMethod.TABLET_INITIALS)
                .filter(s -> s.getEvidenceUri() != null && !s.getEvidenceUri().isBlank())
                .sorted(Comparator.comparing(DocumentSignatureEntity::getId,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .collect(Collectors.toList());
    }

    static String fingerprint(List<DocumentSignatureEntity> signatures) {
        return signatures.stream().map(s -> String.valueOf(s.getId())).collect(Collectors.joining(","));
    }

    /** CLIENT signs the client field; every other role (MANAGER, ADMIN, ...) the executor field. */
    static PdfSignatureStamper.Party partyOf(DocumentSignatureEntity s) {
        return CLIENT_ROLE.equalsIgnoreCase(s.getSignerRole())
                ? PdfSignatureStamper.Party.CLIENT
                : PdfSignatureStamper.Party.EXECUTOR;
    }
}
