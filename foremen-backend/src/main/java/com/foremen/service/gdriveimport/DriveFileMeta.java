package com.foremen.service.gdriveimport;

import java.time.Instant;
import java.util.List;

/**
 * FOR-05-04b (Requirement 2.2) - metadata of one Drive entry visible to the service account.
 *
 * @param id           Drive file id
 * @param name         file name
 * @param mimeType     Drive MIME type
 * @param modifiedTime last modification time, may be {@code null}
 * @param parents      parent folder ids (empty when unknown)
 * @param size         size in bytes; {@code null} for folders and Google Sheets
 */
public record DriveFileMeta(String id, String name, String mimeType, Instant modifiedTime,
                            List<String> parents, Long size) {

    public static final String MIME_FOLDER = "application/vnd.google-apps.folder";
    public static final String MIME_GOOGLE_SHEET = "application/vnd.google-apps.spreadsheet";
    public static final String MIME_XLSX =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    public DriveFileMeta {
        parents = parents == null ? List.of() : List.copyOf(parents);
    }

    public boolean isFolder() {
        return MIME_FOLDER.equals(mimeType);
    }

    public boolean isGoogleSheet() {
        return MIME_GOOGLE_SHEET.equals(mimeType);
    }

    public boolean isXlsx() {
        return MIME_XLSX.equals(mimeType);
    }
}
