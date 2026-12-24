package com.foremen.service.image;

import org.springframework.web.multipart.MultipartFile;

/**
 * Shared, reusable seam for entity images (FOR-04-17, Requirement 7.1), consumed by
 * {@code ConstructionMaterial} images, {@code MaterialProducer} images, and available for later
 * reuse by FOR-04-18 finishing-material photos.
 *
 * <p>The upload is <strong>backend-mediated</strong> (model B): the frontend posts the file to a
 * Foremen backend endpoint, the backend stores the object in a Google Cloud Storage bucket and
 * returns a reference; there is no direct-from-frontend signed-URL upload (Requirement 7.2). The
 * storage model is <strong>object-key based</strong> (model C): the referencing entity persists
 * only the nullable bucket-relative OBJECT KEY, and the public CDN URL is constructed at read time
 * from the object key plus a configured CDN base (Requirement 7.3, 7.4). Object keys are namespaced
 * per entity kind, e.g. {@code producers/{uuid}.{ext}} and
 * {@code construction-materials/{uuid}.{ext}} (Requirement 7.5).
 *
 * <p>All configuration (bucket name, CDN base URL, credentials, maximum upload size and the
 * reconciliation schedule) is read from {@code application.yml}/environment via
 * {@link com.foremen.config.image.ImageStorageProperties}; nothing is hardcoded (Requirement 7.11).
 * When image storage is not configured, a disabled implementation is wired whose {@link #store}
 * rejects uploads gracefully and whose {@link #toCdnUrl} returns {@code null}, so existing entities
 * keep working without images and {@link #isConfigured()} reports {@code false} (Requirement 7.12).
 *
 * <p>This spec defines only the seam. The concrete GCS implementation, the disabled fallback, the
 * upload controller and the reconciliation job are delivered by the sibling tasks 3.2–3.5.
 */
public interface ImageStorage {

    /**
     * Validate and store an uploaded image under the given key namespace, returning the
     * bucket-relative OBJECT KEY (not the CDN URL).
     *
     * <p>Implementations MUST reject any content type outside {@code image/png}, {@code image/jpeg}
     * and {@code image/webp} (Requirement 7.6) and any file larger than the configured maximum
     * upload size (Requirement 7.7) with a client-error, storing nothing. The returned key is
     * namespaced under {@code keyNamespace} (e.g. {@code "producers/"},
     * {@code "construction-materials/"}), producing keys such as {@code producers/{uuid}.{ext}}
     * (Requirement 7.5).
     *
     * @param file the uploaded image; must be a permitted image type within the size limit
     * @param keyNamespace the per-entity-kind prefix under which the object key is created
     * @return the stored bucket-relative object key
     */
    String store(MultipartFile file, String keyNamespace);

    /**
     * Store an arbitrary (already-validated) binary object under the given key namespace, returning
     * the bucket-relative OBJECT KEY. Unlike {@link #store}, this does NOT enforce the image-only
     * content-type allow-list — it is used by callers that validate their own allowed types
     * (e.g. the document-signing media service, which permits {@code application/pdf} alongside the
     * raster image types). The object key extension is derived from the content type, falling back
     * to {@code bin} for an unrecognized type.
     *
     * <p>Still rejects an empty upload, storing nothing. It applies no size cap: the caller enforces its
     * own limit (FOR-05-04e). When storage is not configured the disabled implementation rejects the call
     * gracefully, exactly like {@link #store}.
     *
     * @param file         the already-validated binary upload; must be non-empty within the size limit
     * @param keyNamespace the per-entity-kind prefix under which the object key is created
     * @return the stored bucket-relative object key
     */
    String storeObject(MultipartFile file, String keyNamespace);

    /**
     * Build the public CDN URL from a stored object key as {@code cdnBase + "/" + objectKey}.
     *
     * <p>Pure, null-safe read-time resolution with no I/O: a {@code null} object key yields a
     * {@code null} URL (Requirement 7.3, 7.4).
     *
     * @param objectKey the stored bucket-relative object key, or {@code null}
     * @return the resolved CDN URL, or {@code null} when {@code objectKey} is {@code null}
     */
    String toCdnUrl(String objectKey);

    /**
     * A URL the browser can load. An address that is already absolute is returned as-is. A bucket
     * key is a short-lived signed URL, because the media bucket is private and the plain CDN
     * address answers 403. Falls back to {@link #toCdnUrl} when signing is not available.
     */
    default String readableUrl(String objectKey) {
        if (objectKey == null || objectKey.isBlank()) {
            return null;
        }
        if (objectKey.startsWith("http://") || objectKey.startsWith("https://")) {
            return objectKey;
        }
        try {
            String signed = signedDownloadUrl(objectKey, 3600);
            if (signed != null && !signed.isBlank()) {
                return signed;
            }
        } catch (RuntimeException ignored) {
            // Signing is unavailable; the CDN address is the remaining option.
        }
        return toCdnUrl(objectKey);
    }

    /**
     * Delete a bucket object if no database row references it. Called by owning services on image
     * replace/detach/delete (Requirement 7.8, 7.9). Implementations MUST re-check the database for
     * any remaining reference before deleting, so a key still used elsewhere is kept.
     *
     * @param objectKey the previously referenced object key; a {@code null} or blank key is a no-op
     */
    void deleteIfOrphan(String objectKey);

    /**
     * Whether image storage is configured (bucket, CDN base and credentials present). When
     * {@code false}, uploads are rejected gracefully and CDN URL resolution returns {@code null}
     * (Requirement 7.12).
     *
     * @return {@code true} when image storage is configured and uploads are accepted
     */
    boolean isConfigured();

    /**
     * Read the stored bytes of a previously stored object back into memory. Used by callers that
     * must re-process an already-stored upload without a re-upload — e.g. the FOR-06-03 procurement
     * re-process, which re-runs OCR + matching on the originally stored raw bytes (R8.1).
     *
     * <p>Returns {@code null} when the object key is {@code null}/blank or when storage is not
     * configured (the disabled fallback has no bucket to read from). Implementations throw a
     * client-error when a configured bucket has no object under the given key.
     *
     * @param objectKey the stored bucket-relative object key, or {@code null}
     * @return the stored object bytes, or {@code null} when the key is {@code null}/blank or storage
     *         is not configured
     */
    byte[] readObject(String objectKey);

    /**
     * Build a short-lived, one-time V4 signed download URL for a PRIVATE object (FOR-05-08: the
     * signing artifacts live in a private bucket and are served only via time-boxed signed URLs,
     * never a public CDN link).
     *
     * <p>Signing is performed through Google's IAM {@code signBlob} service (keyless) — the backend
     * never holds a service-account private key. Implementations without a configured bucket return
     * {@code null}.
     *
     * @param objectKey   the stored bucket-relative object key, or {@code null}
     * @param ttlSeconds  the URL time-to-live in seconds
     * @return a time-boxed signed GET URL, or {@code null} when storage is not configured or
     *         {@code objectKey} is {@code null}
     */
    String signedDownloadUrl(String objectKey, long ttlSeconds);

    /**
     * A signed GET URL that makes the browser save the object ({@code Content-Disposition: attachment}); a
     * cross-origin signed URL ignores the HTML {@code download} attribute. Storages that cannot force it return
     * the plain signed URL.
     */
    default String signedAttachmentUrl(String objectKey, long ttlSeconds, String fileName) {
        return signedDownloadUrl(objectKey, ttlSeconds);
    }

    /**
     * An object present in the bucket: its key and creation time (when known).
     *
     * @param key       the bucket-relative object key
     * @param createdAt the creation instant, or {@code null} when unknown
     */
    record StoredObject(String key, java.time.Instant createdAt) {
    }

    /**
     * List the objects whose key starts with the given prefix. Used by cleanup passes that must find
     * objects no database row points at (FOR-05-02 rooms-import orphan sweep). The default returns an
     * empty list, which is correct for implementations without a bucket.
     *
     * @param prefix the bucket-relative key prefix, e.g. {@code "rooms-import/"}
     * @return the matching objects, never {@code null}
     */
    default java.util.List<StoredObject> listObjects(String prefix) {
        return java.util.List.of();
    }
}
