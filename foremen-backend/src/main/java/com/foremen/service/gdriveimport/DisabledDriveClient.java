package com.foremen.service.gdriveimport;

import com.foremen.exception.ForemenApiException;
import org.springframework.http.HttpStatus;

import java.nio.file.Path;

/**
 * FOR-05-04b (Requirement 18.2) - wired when the import is off; every call answers
 * {@code error.gdrive.notConfigured} so the application starts without Drive credentials.
 */
public class DisabledDriveClient implements DriveClient {

    public static final String CODE = "error.gdrive.notConfigured";

    private static ForemenApiException notConfigured() {
        return new ForemenApiException(HttpStatus.SERVICE_UNAVAILABLE, CODE);
    }

    @Override
    public DriveFilePage list(String folderId, String query, String pageToken) {
        throw notConfigured();
    }

    @Override
    public DriveFileMeta metadata(String fileId) {
        throw notConfigured();
    }

    @Override
    public void download(String fileId, Path target) {
        throw notConfigured();
    }

    @Override
    public void exportXlsx(String fileId, Path target) {
        throw notConfigured();
    }

    @Override
    public DriveFileCopy copyForPurchase(String fileId) {
        throw notConfigured();
    }

    @Override
    public String serviceAccountEmail() {
        return null;
    }
}
