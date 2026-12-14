package com.foremen.service.gdriveimport;

import java.nio.file.Path;

/**
 * FOR-05-04b (design B1, Requirement 2) - read-only access to Google Drive with the service account.
 *
 * <p>Failures are {@link com.foremen.exception.ForemenApiException}s with the codes
 * {@code error.gdrive.notConfigured}, {@code forbidden}, {@code notFound}, {@code tooLarge},
 * {@code notWorkbook}, {@code unsupportedType} and {@code unavailable}. Implementations never log
 * tokens or file content.
 */
public interface DriveClient {

    /**
     * Lists folders, {@code .xlsx} files and Google Sheets.
     *
     * @param folderId  folder to list; blank means the root shared with the service account
     * @param query     optional name search
     * @param pageToken optional token from the previous page
     */
    DriveFilePage list(String folderId, String query, String pageToken);

    /** Metadata of one file; used for the early access check at start. */
    DriveFileMeta metadata(String fileId);

    /** Downloads an {@code .xlsx} file into {@code target}; checks the size limit and the workbook. */
    void download(String fileId, Path target);

    /** Exports a Google Sheet to {@code .xlsx} into {@code target}; checks size and workbook. */
    void exportXlsx(String fileId, Path target);

    /**
     * Fetches a file for a purchase document. Only {@code image/*} and {@code application/pdf} within
     * the configured size limit are accepted.
     */
    DriveFileCopy copyForPurchase(String fileId);

    /** E-mail of the service account the folder must be shared with; {@code null} when unknown. */
    String serviceAccountEmail();

    /**
     * Downloads or exports the workbook depending on its type.
     *
     * @return the metadata of the fetched file
     */
    default DriveFileMeta fetchWorkbook(String fileId, Path target) {
        DriveFileMeta meta = metadata(fileId);
        if (meta.isGoogleSheet()) {
            exportXlsx(fileId, target);
        } else {
            download(fileId, target);
        }
        return meta;
    }
}
