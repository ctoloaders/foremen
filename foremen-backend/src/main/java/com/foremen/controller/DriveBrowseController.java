package com.foremen.controller;

import java.time.Instant;
import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.foremen.config.security.RequiresPermission;
import com.foremen.service.gdriveimport.DriveClient;
import com.foremen.service.gdriveimport.DriveFileMeta;
import com.foremen.service.gdriveimport.DriveFilePage;

import lombok.RequiredArgsConstructor;

/**
 * FOR-05-04b (Requirements 2.2, 2.3, 18.1; design B6) - lists the Drive folders and workbooks visible
 * to the service account so the user can pick the file to import.
 *
 * <p>Guarded like project creation ({@code PROJECTS}/{@code CREATE}); no new ABAC resource (design D9).
 * When the import is off the wired client is {@code DisabledDriveClient}, so the list answers
 * {@code 503 error.gdrive.notConfigured}.
 */
@RestController
@RequestMapping("/api/gdrive")
@RequiredArgsConstructor
public class DriveBrowseController {

    private final DriveClient driveClient;

    @GetMapping("/files")
    @RequiresPermission(resource = "PROJECTS", operation = "CREATE")
    public DriveFilesResponse list(@RequestParam(required = false) String folderId,
                                   @RequestParam(required = false) String query,
                                   @RequestParam(required = false) String pageToken) {
        DriveFilePage page = driveClient.list(blankToNull(folderId), blankToNull(query), blankToNull(pageToken));
        List<DriveFileResponse> items = page.items().stream().map(DriveFileResponse::of).toList();
        return new DriveFilesResponse(items, page.nextPageToken(), driveClient.serviceAccountEmail());
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /** One entry of the listing. */
    public record DriveFileResponse(String id, String name, String mimeType, Instant modifiedTime,
                                    @JsonProperty("isFolder") boolean isFolder) {
        static DriveFileResponse of(DriveFileMeta m) {
            return new DriveFileResponse(m.id(), m.name(), m.mimeType(), m.modifiedTime(), m.isFolder());
        }
    }

    /** Listing page plus the e-mail the folder has to be shared with. */
    public record DriveFilesResponse(List<DriveFileResponse> items, String nextPageToken,
                                     String serviceAccountEmail) {
    }
}
