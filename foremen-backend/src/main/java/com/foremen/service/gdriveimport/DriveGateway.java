package com.foremen.service.gdriveimport;

import com.google.api.services.drive.model.File;
import com.google.api.services.drive.model.FileList;

import java.io.IOException;
import java.io.OutputStream;

/**
 * Thin seam over the Drive v3 SDK calls used by {@link GoogleDriveClient}; unit tests replace it.
 */
interface DriveGateway {

    FileList list(String q, String pageToken, int pageSize) throws IOException;

    File get(String fileId) throws IOException;

    void download(String fileId, OutputStream out) throws IOException;

    void export(String fileId, String mimeType, OutputStream out) throws IOException;

    String serviceAccountEmail();
}
