package com.foremen.service.gdriveimport;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.service.ai.GeminiClientFactory;
import com.google.api.client.googleapis.javanet.GoogleNetHttpTransport;
import com.google.api.client.json.gson.GsonFactory;
import com.google.api.services.drive.Drive;
import com.google.api.services.drive.DriveScopes;
import com.google.api.services.drive.model.File;
import com.google.api.services.drive.model.FileList;
import com.google.auth.http.HttpCredentialsAdapter;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.auth.oauth2.ServiceAccountCredentials;

import java.io.IOException;
import java.io.OutputStream;
import java.security.GeneralSecurityException;
import java.util.List;

/**
 * Production {@link DriveGateway}: Drive v3 with the service account and the read-only scope. The
 * client is built lazily so the application starts without credentials.
 */
final class SdkDriveGateway implements DriveGateway {

    private static final String FILE_FIELDS = "id,name,mimeType,modifiedTime,parents,size";

    private final GdriveImportProperties properties;
    private volatile Drive drive;
    private volatile GoogleCredentials credentials;

    SdkDriveGateway(GdriveImportProperties properties) {
        this.properties = properties;
    }

    private Drive drive() throws IOException {
        Drive local = drive;
        if (local == null) {
            synchronized (this) {
                local = drive;
                if (local == null) {
                    local = build();
                    drive = local;
                }
            }
        }
        return local;
    }

    private Drive build() throws IOException {
        GoogleCredentials base = GeminiClientFactory.resolveCredentials(
                properties.credentials().path(), properties.credentials().location());
        if (base == null) {
            base = GoogleCredentials.getApplicationDefault();
        }
        credentials = base.createScoped(List.of(DriveScopes.DRIVE_READONLY));
        try {
            return new Drive.Builder(GoogleNetHttpTransport.newTrustedTransport(),
                    GsonFactory.getDefaultInstance(), new HttpCredentialsAdapter(credentials))
                    .setApplicationName("foremen-gdrive-import")
                    .build();
        } catch (GeneralSecurityException e) {
            throw new IOException("Drive transport init failed", e);
        }
    }

    @Override
    public FileList list(String q, String pageToken, int pageSize) throws IOException {
        Drive.Files.List request = drive().files().list()
                .setQ(q)
                .setPageSize(pageSize)
                .setOrderBy("folder,name")
                .setSupportsAllDrives(true)
                .setIncludeItemsFromAllDrives(true)
                .setFields("nextPageToken,files(" + FILE_FIELDS + ")");
        if (pageToken != null && !pageToken.isBlank()) {
            request.setPageToken(pageToken);
        }
        return request.execute();
    }

    @Override
    public File get(String fileId) throws IOException {
        return drive().files().get(fileId)
                .setSupportsAllDrives(true)
                .setFields(FILE_FIELDS)
                .execute();
    }

    @Override
    public void download(String fileId, OutputStream out) throws IOException {
        drive().files().get(fileId).setSupportsAllDrives(true).executeMediaAndDownloadTo(out);
    }

    @Override
    public void export(String fileId, String mimeType, OutputStream out) throws IOException {
        drive().files().export(fileId, mimeType).executeMediaAndDownloadTo(out);
    }

    @Override
    public String serviceAccountEmail() {
        try {
            drive();
        } catch (IOException e) {
            return null;
        }
        return credentials instanceof ServiceAccountCredentials sa ? sa.getClientEmail() : null;
    }
}
