package com.foremen.service.document;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Optional;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.config.image.ImageStorageProperties;
import com.foremen.dao.DocumentVersionDao;
import com.foremen.dao.model.DocumentSignatureEntity;
import com.foremen.dao.model.DocumentStatus;
import com.foremen.dao.model.DocumentVersionEntity;
import com.foremen.dao.model.DocumentVersionKind;
import com.foremen.dao.model.SignableDocumentEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.image.ImageStorage;

/**
 * FOR-05-08 Round 11 item 5: the version chain of a document. Sequence 0 is the original (the
 * frozen or uploaded file, own checksum, never rewritten); every completed signature appends one
 * {@code SIGNED_VERSION}. The file a signer downloads to sign on is always the latest version, so
 * the first signer gets the original and each next signer the copy the previous one uploaded.
 *
 * <p>Two signers finishing at once cannot both take the same sequence: the unique key
 * {@code (document_id, sequence)} rejects the second one with 409.
 */
@Service
public class DocumentVersionService {

    static final String VERSION_CONFLICT_MESSAGE = "error.document.version.conflict";

    private final DocumentVersionDao versionDao;
    private final ImageStorage objectStorage;
    private final ImageStorageProperties storageProperties;

    public DocumentVersionService(DocumentVersionDao versionDao, ImageStorage objectStorage,
                                  ImageStorageProperties storageProperties) {
        this.versionDao = versionDao;
        this.objectStorage = objectStorage;
        this.storageProperties = storageProperties;
    }

    /** The file to download to sign on: the latest version, or {@code null} while DRAFT / no artifact. */
    public record SignCopy(String url, int sequence, DocumentVersionKind kind, String sha256,
                           String fileName, String contentType) {
    }

    /** One stored version, without the private object key. */
    public record VersionDto(int sequence, DocumentVersionKind kind, String sha256, String fileName,
                             String contentType, Long signatureId, java.time.LocalDateTime createdAt) {
    }

    /**
     * Makes sure the original exists (sequence 0). Called when the document is frozen and lazily for
     * a document frozen before versions existed.
     */
    @Transactional
    public DocumentVersionEntity ensureOriginal(SignableDocumentEntity doc) {
        Optional<DocumentVersionEntity> existing = versionDao.findByDocumentIdOrderBySequenceAsc(doc.getId())
                .stream().filter(v -> v.getKind() == DocumentVersionKind.ORIGINAL).findFirst();
        if (existing.isPresent()) {
            return existing.get();
        }
        if (doc.getStatus() == DocumentStatus.DRAFT || doc.getDocumentUri() == null
                || doc.getDocumentUri().isBlank() || doc.getContentHash() == null) {
            return null;
        }
        DocumentVersionEntity original = new DocumentVersionEntity();
        original.setDocument(doc);
        original.setKind(DocumentVersionKind.ORIGINAL);
        original.setSequence(0);
        original.setStorageUri(doc.getDocumentUri());
        original.setSha256(doc.getContentHash());
        original.setFileName("document-" + doc.getId() + ".pdf");
        original.setContentType("application/pdf");
        return versionDao.save(original);
    }

    /**
     * Appends the file produced by one completed signature as the next version. Idempotent on the
     * storage key: a copy that is already recorded is returned unchanged.
     */
    @Transactional
    public DocumentVersionEntity appendSigned(SignableDocumentEntity doc, DocumentSignatureEntity signature,
                                              String storageUri, byte[] bytes, String fileName,
                                              String contentType) {
        ensureOriginal(doc);
        List<DocumentVersionEntity> chain = versionDao.findByDocumentIdOrderBySequenceAsc(doc.getId());
        for (DocumentVersionEntity v : chain) {
            if (storageUri.equals(v.getStorageUri())) {
                return v;
            }
        }
        int next = chain.isEmpty() ? 1 : chain.get(chain.size() - 1).getSequence() + 1;
        DocumentVersionEntity version = new DocumentVersionEntity();
        version.setDocument(doc);
        version.setKind(DocumentVersionKind.SIGNED_VERSION);
        version.setSequence(next);
        version.setStorageUri(storageUri);
        version.setSha256(sha256Hex(bytes));
        version.setFileName(fileName);
        version.setContentType(contentType);
        version.setSignature(signature);
        try {
            return versionDao.saveAndFlush(version);
        } catch (DataIntegrityViolationException e) {
            throw new ForemenApiException(HttpStatus.CONFLICT, VERSION_CONFLICT_MESSAGE);
        }
    }

    /** The latest version of a document, creating the original lazily for an older frozen document. */
    @Transactional
    public Optional<DocumentVersionEntity> latest(SignableDocumentEntity doc) {
        ensureOriginal(doc);
        return versionDao.findFirstByDocumentIdOrderBySequenceDesc(doc.getId());
    }

    /** The whole chain, oldest first. */
    @Transactional
    public List<VersionDto> list(SignableDocumentEntity doc) {
        ensureOriginal(doc);
        return versionDao.findByDocumentIdOrderBySequenceAsc(doc.getId()).stream()
                .map(v -> new VersionDto(v.getSequence(), v.getKind(), v.getSha256(), v.getFileName(),
                        v.getContentType(), v.getSignature() == null ? null : v.getSignature().getId(),
                        v.getCreatedDate()))
                .toList();
    }

    /** The signed download URL of the latest version, or {@code null} when there is nothing to sign yet. */
    @Transactional
    public SignCopy signCopy(SignableDocumentEntity doc) {
        if (doc.getStatus() == DocumentStatus.DRAFT) {
            return null;
        }
        Optional<DocumentVersionEntity> latest = latest(doc);
        if (latest.isEmpty()) {
            return null;
        }
        DocumentVersionEntity v = latest.get();
        String url = objectStorage.signedDownloadUrl(v.getStorageUri(), storageProperties.signedUrlTtlSeconds());
        return new SignCopy(url, v.getSequence(), v.getKind(), v.getSha256(), v.getFileName(),
                v.getContentType());
    }

    /** Lowercase hex sha-256 of the bytes. */
    public static String sha256Hex(byte[] bytes) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(bytes == null ? new byte[0] : bytes);
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new ForemenApiException(HttpStatus.INTERNAL_SERVER_ERROR, "error.document.hash.failed");
        }
    }

    static String sha256Hex(String text) {
        return sha256Hex(text.getBytes(StandardCharsets.UTF_8));
    }
}
