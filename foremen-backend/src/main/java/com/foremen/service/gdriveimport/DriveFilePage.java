package com.foremen.service.gdriveimport;

import java.util.List;

/**
 * FOR-05-04b (Requirement 2.2) - one page of the Drive listing.
 *
 * @param items         folders, {@code .xlsx} files and Google Sheets
 * @param nextPageToken token of the next page, {@code null} on the last page
 */
public record DriveFilePage(List<DriveFileMeta> items, String nextPageToken) {

    public DriveFilePage {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
