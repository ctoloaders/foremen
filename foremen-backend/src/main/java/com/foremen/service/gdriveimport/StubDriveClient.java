package com.foremen.service.gdriveimport;

import com.foremen.exception.ForemenApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.http.HttpStatus;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * FOR-05-04b - Drive client for the docker profile and tests: serves the {@code .xlsx} fixtures found
 * under {@code classpath:gdrive-import/stub-drive/} as a flat folder, with no Google calls. A fixture
 * {@code name.xlsx} has the id {@code stub-name}. {@link #copyForPurchase(String)} answers a 1x1 PNG
 * for any id.
 */
public class StubDriveClient implements DriveClient {

    public static final String STUB_EMAIL = "foremen-stub@example.iam.gserviceaccount.com";
    static final String ID_PREFIX = "stub-";
    private static final String PATTERN = "classpath*:gdrive-import/stub-drive/*.xlsx";
    private static final byte[] PNG_1X1 = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");

    private static final Logger log = LoggerFactory.getLogger(StubDriveClient.class);

    private final String pattern;
    private volatile Map<String, Resource> fixtures;

    public StubDriveClient() {
        this(PATTERN);
    }

    /** Serves the {@code .xlsx} files matched by a Spring resource pattern (tests point it at a directory). */
    public StubDriveClient(String pattern) {
        this.pattern = pattern;
    }

    @Override
    public DriveFilePage list(String folderId, String query, String pageToken) {
        String needle = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        List<DriveFileMeta> items = new ArrayList<>();
        if (folderId == null || folderId.isBlank()) {
            for (Map.Entry<String, Resource> e : fixtures().entrySet()) {
                String name = e.getValue().getFilename();
                if (name != null && name.toLowerCase(Locale.ROOT).contains(needle)) {
                    items.add(meta(e.getKey(), name));
                }
            }
        }
        return new DriveFilePage(items, null);
    }

    @Override
    public DriveFileMeta metadata(String fileId) {
        Resource r = fixtures().get(fileId);
        if (r == null) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, GoogleDriveClient.CODE_NOT_FOUND);
        }
        return meta(fileId, r.getFilename());
    }

    @Override
    public void download(String fileId, Path target) {
        Resource r = fixtures().get(fileId);
        if (r == null) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, GoogleDriveClient.CODE_NOT_FOUND);
        }
        try (InputStream in = r.getInputStream()) {
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new ForemenApiException(HttpStatus.BAD_GATEWAY, GoogleDriveClient.CODE_UNAVAILABLE);
        }
    }

    @Override
    public void exportXlsx(String fileId, Path target) {
        download(fileId, target);
    }

    @Override
    public DriveFileCopy copyForPurchase(String fileId) {
        return new DriveFileCopy("stub-" + fileId + ".png", "image/png", PNG_1X1.clone());
    }

    @Override
    public String serviceAccountEmail() {
        return STUB_EMAIL;
    }

    private static DriveFileMeta meta(String id, String name) {
        return new DriveFileMeta(id, name, DriveFileMeta.MIME_XLSX, Instant.EPOCH, List.of(), null);
    }

    private Map<String, Resource> fixtures() {
        Map<String, Resource> local = fixtures;
        if (local == null) {
            synchronized (this) {
                local = fixtures;
                if (local == null) {
                    local = load(pattern);
                    fixtures = local;
                }
            }
        }
        return local;
    }

    private static Map<String, Resource> load(String pattern) {
        Map<String, Resource> map = new LinkedHashMap<>();
        try {
            for (Resource r : new PathMatchingResourcePatternResolver().getResources(pattern)) {
                String name = r.getFilename();
                if (name != null) {
                    String base = name.substring(0, name.length() - ".xlsx".length());
                    map.put(ID_PREFIX + base, r);
                }
            }
        } catch (IOException e) {
            log.warn("gdrive stub: cannot scan fixtures");
        }
        log.info("gdrive stub: fixtures={}", map.size());
        return map;
    }
}
