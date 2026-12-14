package com.foremen.service.gdriveimport;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.exception.ForemenApiException;
import com.google.api.client.googleapis.json.GoogleJsonResponseException;
import com.google.api.client.http.HttpResponseException;
import com.google.api.services.drive.model.File;
import com.google.api.services.drive.model.FileList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;

import java.io.ByteArrayOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * FOR-05-04b (design B1, Requirements 2, 18) - Drive access with the service account and the
 * read-only scope. Lists folders, {@code .xlsx} files and Google Sheets, downloads or exports a
 * workbook, and fetches purchase files. Logs carry ids, counts and codes only, never tokens, names
 * or content.
 */
public class GoogleDriveClient implements DriveClient {

    private static final Logger log = LoggerFactory.getLogger(GoogleDriveClient.class);

    static final String CODE_FORBIDDEN = "error.gdrive.forbidden";
    static final String CODE_NOT_FOUND = "error.gdrive.notFound";
    static final String CODE_TOO_LARGE = "error.gdrive.tooLarge";
    static final String CODE_NOT_WORKBOOK = "error.gdrive.notWorkbook";
    static final String CODE_UNSUPPORTED_TYPE = "error.gdrive.unsupportedType";
    static final String CODE_UNAVAILABLE = "error.gdrive.unavailable";

    private static final Pattern DRIVE_ID = Pattern.compile("[A-Za-z0-9_-]{1,128}");
    private static final Pattern SHEET_NAME = Pattern.compile("<sheet\\s[^>]*?name=\"([^\"]*)\"");
    private static final int PAGE_SIZE = 100;
    private static final int MAX_QUERY_CHARS = 100;
    private static final long MAX_WORKBOOK_XML_BYTES = 2L * 1024 * 1024;

    private static final String TYPE_FILTER = "(mimeType='" + DriveFileMeta.MIME_FOLDER
            + "' or mimeType='" + DriveFileMeta.MIME_XLSX
            + "' or mimeType='" + DriveFileMeta.MIME_GOOGLE_SHEET + "')";

    private final DriveGateway gateway;
    private final long maxFileBytes;

    public GoogleDriveClient(GdriveImportProperties properties) {
        this(new SdkDriveGateway(properties), properties.maxFileSize().toBytes());
    }

    GoogleDriveClient(DriveGateway gateway, long maxFileBytes) {
        this.gateway = gateway;
        this.maxFileBytes = maxFileBytes;
    }

    @Override
    public DriveFilePage list(String folderId, String query, String pageToken) {
        StringBuilder q = new StringBuilder("trashed=false and ").append(TYPE_FILTER);
        if (folderId == null || folderId.isBlank()) {
            q.append(" and sharedWithMe=true");
        } else {
            q.append(" and '").append(requireId(folderId)).append("' in parents");
        }
        if (query != null && !query.isBlank()) {
            String trimmed = query.strip();
            if (trimmed.length() > MAX_QUERY_CHARS) {
                trimmed = trimmed.substring(0, MAX_QUERY_CHARS);
            }
            q.append(" and name contains '").append(escape(trimmed)).append('\'');
        }
        try {
            FileList result = gateway.list(q.toString(), blankToNull(pageToken), PAGE_SIZE);
            List<DriveFileMeta> items = new ArrayList<>();
            if (result.getFiles() != null) {
                for (File f : result.getFiles()) {
                    items.add(toMeta(f));
                }
            }
            log.debug("gdrive list: items={}, hasNext={}", items.size(), result.getNextPageToken() != null);
            return new DriveFilePage(items, result.getNextPageToken());
        } catch (IOException e) {
            throw map(e, "list");
        }
    }

    @Override
    public DriveFileMeta metadata(String fileId) {
        requireId(fileId);
        try {
            return toMeta(gateway.get(fileId));
        } catch (IOException e) {
            throw map(e, "metadata");
        }
    }

    @Override
    public void download(String fileId, Path target) {
        DriveFileMeta meta = metadata(fileId);
        if (meta.isFolder() || meta.isGoogleSheet()) {
            throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, CODE_NOT_WORKBOOK);
        }
        if (meta.size() != null && meta.size() > maxFileBytes) {
            throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, CODE_TOO_LARGE,
                    megabytes(maxFileBytes));
        }
        writeWorkbook(target, "download", out -> gateway.download(fileId, out));
    }

    @Override
    public void exportXlsx(String fileId, Path target) {
        requireId(fileId);
        writeWorkbook(target, "export", out -> gateway.export(fileId, DriveFileMeta.MIME_XLSX, out));
    }

    @Override
    public DriveFileCopy copyForPurchase(String fileId) {
        DriveFileMeta meta = metadata(fileId);
        String mime = meta.mimeType() == null ? "" : meta.mimeType().toLowerCase(Locale.ROOT);
        if (!(mime.startsWith("image/") || mime.equals("application/pdf"))) {
            throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, CODE_UNSUPPORTED_TYPE);
        }
        if (meta.size() != null && meta.size() > maxFileBytes) {
            throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, CODE_TOO_LARGE,
                    megabytes(maxFileBytes));
        }
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (OutputStream out = new LimitedOutputStream(buffer, maxFileBytes)) {
            gateway.download(fileId, out);
        } catch (IOException e) {
            throw map(e, "copy");
        }
        log.debug("gdrive copy: bytes={}", buffer.size());
        return new DriveFileCopy(meta.name(), meta.mimeType(), buffer.toByteArray());
    }

    @Override
    public String serviceAccountEmail() {
        return gateway.serviceAccountEmail();
    }

    // -------------------------------------------------------------------------------------------

    @FunctionalInterface
    private interface Transfer {
        void run(OutputStream out) throws IOException;
    }

    private void writeWorkbook(Path target, String op, Transfer transfer) {
        try {
            try (OutputStream out = new LimitedOutputStream(Files.newOutputStream(target), maxFileBytes)) {
                transfer.run(out);
            }
            verifyWorkbook(target);
            log.debug("gdrive {}: bytes={}", op, Files.size(target));
        } catch (ForemenApiException e) {
            deleteQuietly(target);
            throw e;
        } catch (IOException e) {
            deleteQuietly(target);
            throw map(e, op);
        }
    }

    /** Requirement 2.5: a zip with {@code xl/workbook.xml} listing an {@code Oferta} or {@code Wymiary} sheet. */
    static void verifyWorkbook(Path file) {
        try (ZipFile zip = new ZipFile(file.toFile())) {
            ZipEntry entry = zip.getEntry("xl/workbook.xml");
            if (entry == null) {
                throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, CODE_NOT_WORKBOOK);
            }
            String xml;
            try (InputStream in = zip.getInputStream(entry)) {
                byte[] bytes = in.readNBytes((int) MAX_WORKBOOK_XML_BYTES);
                xml = new String(bytes, StandardCharsets.UTF_8);
            }
            Matcher m = SHEET_NAME.matcher(xml);
            while (m.find()) {
                String name = m.group(1).strip().toLowerCase(Locale.ROOT);
                if (name.equals("oferta") || name.equals("wymiary")) {
                    return;
                }
            }
            throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, CODE_NOT_WORKBOOK);
        } catch (IOException | RuntimeException e) {
            if (e instanceof ForemenApiException fe) {
                throw fe;
            }
            throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, CODE_NOT_WORKBOOK);
        }
    }

    private ForemenApiException map(IOException e, String op) {
        if (e instanceof SizeLimitExceededIOException) {
            return new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, CODE_TOO_LARGE,
                    megabytes(maxFileBytes));
        }
        if (e instanceof HttpResponseException http) {
            int status = http.getStatusCode();
            String reason = reason(e);
            log.warn("gdrive {} failed: status={}, reason={}", op, status, reason);
            if (reason != null && reason.toLowerCase(Locale.ROOT).contains("sizelimit")) {
                return new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, CODE_TOO_LARGE,
                        megabytes(maxFileBytes));
            }
            if (status == 403) {
                return new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, CODE_FORBIDDEN);
            }
            if (status == 404) {
                return new ForemenApiException(HttpStatus.NOT_FOUND, CODE_NOT_FOUND);
            }
            return new ForemenApiException(HttpStatus.BAD_GATEWAY, CODE_UNAVAILABLE);
        }
        log.warn("gdrive {} failed: {}", op, e.getClass().getSimpleName());
        return new ForemenApiException(HttpStatus.BAD_GATEWAY, CODE_UNAVAILABLE);
    }

    private static String reason(IOException e) {
        if (e instanceof GoogleJsonResponseException g && g.getDetails() != null
                && g.getDetails().getErrors() != null && !g.getDetails().getErrors().isEmpty()) {
            return g.getDetails().getErrors().get(0).getReason();
        }
        return null;
    }

    private static DriveFileMeta toMeta(File f) {
        Instant modified = f.getModifiedTime() == null ? null
                : Instant.ofEpochMilli(f.getModifiedTime().getValue());
        Long size = f.getSize();
        return new DriveFileMeta(f.getId(), f.getName(), f.getMimeType(), modified, f.getParents(), size);
    }

    private static String requireId(String id) {
        if (id == null || !DRIVE_ID.matcher(id).matches()) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, CODE_NOT_FOUND);
        }
        return id;
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("'", "\\'");
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static long megabytes(long bytes) {
        return Math.max(1, bytes / (1024 * 1024));
    }

    private static void deleteQuietly(Path p) {
        try {
            Files.deleteIfExists(p);
        } catch (IOException ignored) {
            // best effort
        }
    }

    /** Thrown when a download exceeds the configured size limit. */
    static final class SizeLimitExceededIOException extends IOException {
        SizeLimitExceededIOException() {
            super("size limit exceeded");
        }
    }

    private static final class LimitedOutputStream extends FilterOutputStream {
        private final long max;
        private long written;

        LimitedOutputStream(OutputStream out, long max) {
            super(out);
            this.max = max;
        }

        @Override
        public void write(int b) throws IOException {
            check(1);
            out.write(b);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            check(len);
            out.write(b, off, len);
        }

        private void check(int add) throws IOException {
            written += add;
            if (written > max) {
                throw new SizeLimitExceededIOException();
            }
        }
    }
}
