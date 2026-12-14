package com.foremen.service.gdriveimport.writer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartFile;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.gdriveimport.DriveClient;
import com.foremen.service.gdriveimport.DriveFileCopy;
import com.foremen.service.image.ImageStorage;

/**
 * FOR-05-04b task 4.9 - {@link DriveFileCopier}: URL parsing (only Drive and Docs hosts, a recognizable file
 * id), the per-job cache, the MIME and size checks and the failure mapping.
 *
 * <p>Validates: Requirements 11.3, 11.4, 11.5
 */
class DriveFileCopierTest {

    private static final String ID = "1AbCdEfGhIjKlMnOpQrStUvWxYz_0123-";

    private final DriveClient drive = mock(DriveClient.class);
    private final ImageStorage storage = mock(ImageStorage.class);
    private final GdriveImportProperties props = new GdriveImportProperties(true, null, 4, 20,
            org.springframework.util.unit.DataSize.ofBytes(1024), java.time.Duration.ofSeconds(60),
            java.time.Duration.ofHours(2), new java.math.BigDecimal("1.00"), new java.math.BigDecimal("0.01"),
            true, 120000, "python3", "classpath:gdrive-import/parsers", false, false);
    private final DriveFileCopier copier = new DriveFileCopier(drive, storage, props);

    @ParameterizedTest
    @ValueSource(strings = {
            "https://drive.google.com/file/d/" + ID + "/view?usp=sharing",
            "https://drive.google.com/file/u/0/d/" + ID + "/view",
            "https://drive.google.com/open?id=" + ID,
            "https://drive.google.com/uc?export=download&id=" + ID,
            "https://docs.google.com/document/d/" + ID + "/edit",
            "https://docs.google.com/spreadsheets/d/" + ID + "/edit#gid=0",
            "  https://drive.google.com/file/d/" + ID + "/view  "})
    void acceptsDriveAndDocsLinks(String link) {
        assertThat(DriveFileCopier.extractFileId(link)).contains(ID);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://evil.example.com/file/d/" + ID + "/view",
            "https://drive.google.com.evil.com/file/d/" + ID + "/view",
            "https://drive.google.com@evil.com/file/d/" + ID + "/view",
            "https://evil.com/open?id=" + ID + "&x=drive.google.com",
            "https://example.com/https://drive.google.com/file/d/" + ID,
            "ftp://drive.google.com/file/d/" + ID + "/view",
            "https://drive.google.com:8443/file/d/" + ID + "/view",
            "https://drive.google.com/drive/folders/" + ID,
            "https://drive.google.com/file/d/short/view",
            "https://drive.google.com/open?id=bad id",
            "https://drive.google.com/",
            "not a url",
            "",
            "   "})
    void rejectsOtherHostsAndUnrecognizableIds(String link) {
        assertThat(DriveFileCopier.extractFileId(link)).isEmpty();
    }

    @Test
    void nullLinkIsRejected() {
        assertThat(DriveFileCopier.extractFileId(null)).isEqualTo(Optional.empty());
    }

    @Test
    void sharedFileIsDownloadedOncePerJobAndStoredUnderTheJobPrefix() {
        when(storage.isConfigured()).thenReturn(true);
        when(drive.copyForPurchase(ID)).thenReturn(new DriveFileCopy("a.png", "image/png", new byte[] {1, 2, 3}));
        when(storage.storeObject(any(MultipartFile.class), anyString())).thenReturn("procurement/imported/7/x.png");

        DriveFileCopier.Copy first = copier.copy(7L, ID);
        DriveFileCopier.Copy second = copier.copy(7L, ID);

        assertThat(first.ok()).isTrue();
        assertThat(second).isSameAs(first);
        verify(drive, times(1)).copyForPurchase(ID);
        verify(storage, times(1)).storeObject(any(MultipartFile.class), org.mockito.ArgumentMatchers.eq("procurement/imported/7"));

        copier.release(7L);
        copier.copy(7L, ID);
        verify(drive, times(2)).copyForPurchase(ID);
    }

    @Test
    void failuresAreMappedAndCached() {
        when(storage.isConfigured()).thenReturn(true);
        when(drive.copyForPurchase(ID)).thenThrow(new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY,
                "error.gdrive.forbidden"));

        DriveFileCopier.Copy first = copier.copy(1L, ID);
        copier.copy(1L, ID);

        assertThat(first.ok()).isFalse();
        assertThat(first.failureCode()).isEqualTo("error.gdrive.forbidden");
        verify(drive, times(1)).copyForPurchase(ID);
    }

    @Test
    void wrongMimeAndOversizedContentAreRefusedWithoutStoring() {
        when(storage.isConfigured()).thenReturn(true);
        when(drive.copyForPurchase("html-file-id")).thenReturn(new DriveFileCopy("a", "text/html", new byte[] {1}));
        when(drive.copyForPurchase("big-file-id1")).thenReturn(
                new DriveFileCopy("b", "application/pdf", new byte[2048]));

        assertThat(copier.copy(1L, "html-file-id").failureCode()).isEqualTo(DriveFileCopier.FAILURE_UNSUPPORTED_TYPE);
        assertThat(copier.copy(1L, "big-file-id1").failureCode()).isEqualTo(DriveFileCopier.FAILURE_TOO_LARGE);
        verify(storage, never()).storeObject(any(MultipartFile.class), anyString());
    }

    @Test
    void unconfiguredStorageFailsBeforeDownloading() {
        when(storage.isConfigured()).thenReturn(false);

        assertThat(copier.copy(1L, ID).failureCode()).isEqualTo(DriveFileCopier.FAILURE_STORAGE_UNAVAILABLE);
        verify(drive, never()).copyForPurchase(anyString());
    }
}
