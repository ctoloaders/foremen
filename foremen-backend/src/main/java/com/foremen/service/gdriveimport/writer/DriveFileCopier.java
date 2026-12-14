package com.foremen.service.gdriveimport.writer;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.document.pdf.InMemoryMultipartFile;
import com.foremen.service.gdriveimport.DriveClient;
import com.foremen.service.gdriveimport.DriveFileCopy;
import com.foremen.service.image.ImageStorage;

import lombok.extern.slf4j.Slf4j;

/**
 * FOR-05-04b task 4.9 (Requirements 11.3, 11.4, 11.5; design B10) - copies the Drive file of a purchase row
 * into the object storage.
 *
 * <ul>
 *   <li>Only {@code drive.google.com} and {@code docs.google.com} links with a recognizable file id are
 *       accepted ({@link #extractFileId}); any other URL is never fetched.</li>
 *   <li>One download per Drive file id and job: the result (also a failure) is cached, so rows that share a
 *       file reference the same object.</li>
 *   <li>The content type ({@code image/*} or {@code application/pdf}) and the size are checked again after
 *       {@link DriveClient#copyForPurchase}; the object is stored under
 *       {@code procurement/imported/<jobId>/<uuid>.<ext>}.</li>
 * </ul>
 * A failure never throws: it comes back as a {@link Copy} with a {@code failureCode}.
 */
@Slf4j
@Component
public class DriveFileCopier {

    /** Key prefix of the stored objects; the job id and a random name follow. */
    public static final String KEY_PREFIX = "procurement/imported/";

    public static final String FAILURE_STORAGE_UNAVAILABLE = "error.gdrive.storageUnavailable";
    public static final String FAILURE_UNSUPPORTED_TYPE = "error.gdrive.unsupportedType";
    public static final String FAILURE_TOO_LARGE = "error.gdrive.tooLarge";
    public static final String FAILURE_UNAVAILABLE = "error.gdrive.unavailable";

    private static final Set<String> ALLOWED_HOSTS = Set.of("drive.google.com", "docs.google.com");
    private static final String ID = "[A-Za-z0-9_-]{8,128}";
    /** {@code /file/d/<id>}, {@code /file/u/0/d/<id>}, {@code /document/d/<id>}, {@code /spreadsheets/d/<id>}, ... */
    private static final Pattern PATH_ID = Pattern.compile(
            "^/(?:file|document|spreadsheets|presentation|forms)/(?:u/\\d+/)?d/(" + ID + ")(?:/.*)?$");
    private static final Pattern ID_ONLY = Pattern.compile("^" + ID + "$");

    /**
     * Result of one copy attempt.
     *
     * @param objectKey   key of the stored object; {@code null} on failure
     * @param mimeType    content type of the stored object; {@code null} on failure
     * @param fileName    file name in Drive; {@code null} on failure
     * @param failureCode {@code error.gdrive.*} code; {@code null} on success
     */
    public record Copy(String objectKey, String mimeType, String fileName, String failureCode) {
        public boolean ok() {
            return objectKey != null;
        }

        static Copy failed(String code) {
            return new Copy(null, null, null, code);
        }
    }

    private final DriveClient drive;
    private final ImageStorage storage;
    private final long maxBytes;
    private final Map<Long, Map<String, Copy>> perJob = new ConcurrentHashMap<>();

    public DriveFileCopier(DriveClient drive, ImageStorage storage, GdriveImportProperties properties) {
        this.drive = drive;
        this.storage = storage;
        this.maxBytes = properties.maxFileSize().toBytes();
    }

    /**
     * The Drive file id of a link, or empty when the host is not {@code drive.google.com} /
     * {@code docs.google.com} or no file id can be recognized (folder links included).
     */
    public static Optional<String> extractFileId(String link) {
        if (link == null || link.isBlank()) {
            return Optional.empty();
        }
        URI uri;
        try {
            uri = new URI(link.strip());
        } catch (URISyntaxException e) {
            return Optional.empty();
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (!(scheme.equals("https") || scheme.equals("http")) || !ALLOWED_HOSTS.contains(host)
                || uri.getUserInfo() != null || uri.getPort() != -1) {
            return Optional.empty();
        }
        String path = uri.getPath() == null ? "" : uri.getPath();
        Matcher m = PATH_ID.matcher(path);
        if (m.matches()) {
            return Optional.of(m.group(1));
        }
        String query = uri.getRawQuery();
        if (query != null && (path.equals("/open") || path.equals("/uc") || path.equals("/file/d/view"))) {
            for (String pair : query.split("&")) {
                if (pair.startsWith("id=")) {
                    String id = pair.substring(3);
                    if (ID_ONLY.matcher(id).matches()) {
                        return Optional.of(id);
                    }
                }
            }
        }
        return Optional.empty();
    }

    /** Copies the file once per job; later calls for the same id answer from the cache. */
    public Copy copy(Long jobId, String fileId) {
        return perJob.computeIfAbsent(jobId, k -> new ConcurrentHashMap<>())
                .computeIfAbsent(fileId, id -> doCopy(jobId, id));
    }

    /** Forgets the cache of a finished job. */
    public void release(Long jobId) {
        perJob.remove(jobId);
    }

    private Copy doCopy(Long jobId, String fileId) {
        try {
            if (!storage.isConfigured()) {
                return Copy.failed(FAILURE_STORAGE_UNAVAILABLE);
            }
            DriveFileCopy file = drive.copyForPurchase(fileId);
            String mime = file.mimeType() == null ? "" : file.mimeType().toLowerCase(Locale.ROOT);
            if (!(mime.startsWith("image/") || mime.equals("application/pdf"))) {
                return Copy.failed(FAILURE_UNSUPPORTED_TYPE);
            }
            if (file.content() == null || file.content().length == 0 || file.content().length > maxBytes) {
                return Copy.failed(file.content() != null && file.content().length > maxBytes
                        ? FAILURE_TOO_LARGE : FAILURE_UNAVAILABLE);
            }
            String name = file.name() == null || file.name().isBlank() ? "file" : file.name();
            String key = storage.storeObject(new InMemoryMultipartFile("file", name, mime, file.content()),
                    KEY_PREFIX + jobId);
            return new Copy(key, mime, name, null);
        } catch (ForemenApiException e) {
            log.debug("Gdrive import {}: file copy refused: {}", jobId, e.getMessage());
            return Copy.failed(e.getMessage());
        } catch (RuntimeException e) {
            log.warn("Gdrive import {}: file copy failed: {}", jobId, e.getClass().getSimpleName());
            return Copy.failed(FAILURE_UNAVAILABLE);
        }
    }
}
