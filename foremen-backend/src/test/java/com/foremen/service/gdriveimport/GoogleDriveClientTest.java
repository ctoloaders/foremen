package com.foremen.service.gdriveimport;

import com.foremen.exception.ForemenApiException;
import com.google.api.client.googleapis.json.GoogleJsonError;
import com.google.api.client.googleapis.json.GoogleJsonResponseException;
import com.google.api.client.http.HttpHeaders;
import com.google.api.client.http.HttpResponseException;
import com.google.api.client.util.DateTime;
import com.google.api.services.drive.model.File;
import com.google.api.services.drive.model.FileList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** FOR-05-04b task 2.1 - {@link GoogleDriveClient} against a mocked Drive gateway. */
class GoogleDriveClientTest {

    private static final long LIMIT = 1024;
    private static final String FILE_ID = "1AbC_def-123";

    @TempDir
    Path tmp;

    private final DriveGateway gateway = mock(DriveGateway.class);
    private final GoogleDriveClient client = new GoogleDriveClient(gateway, LIMIT);

    private static File file(String id, String name, String mime, Long size) {
        File f = new File().setId(id).setName(name).setMimeType(mime)
                .setModifiedTime(new DateTime(1_700_000_000_000L)).setParents(List.of("root1"));
        if (size != null) {
            f.setSize(size);
        }
        return f;
    }

    private static byte[] workbook(String sheetName) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bos)) {
            zip.putNextEntry(new ZipEntry("xl/workbook.xml"));
            zip.write(("<workbook><sheets><sheet name=\"" + sheetName + "\" sheetId=\"1\"/></sheets></workbook>")
                    .getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return bos.toByteArray();
    }

    private static GoogleJsonResponseException httpError(int status, String reason) {
        GoogleJsonError error = new GoogleJsonError();
        GoogleJsonError.ErrorInfo info = new GoogleJsonError.ErrorInfo();
        info.setReason(reason);
        error.setErrors(List.of(info));
        return new GoogleJsonResponseException(
                new HttpResponseException.Builder(status, "err", new HttpHeaders()), error);
    }

    private static String code(Throwable t) {
        return ((ForemenApiException) t).getMessageCode();
    }

    @Test
    void listBuildsFilteredQueryAndMapsItems() throws IOException {
        FileList result = new FileList().setNextPageToken("next").setFiles(List.of(
                file("a1", "Estimate.xlsx", DriveFileMeta.MIME_XLSX, 10L),
                file("f1", "Folder", DriveFileMeta.MIME_FOLDER, null),
                file("s1", "Sheet", DriveFileMeta.MIME_GOOGLE_SHEET, null)));
        when(gateway.list(anyString(), any(), anyInt())).thenReturn(result);

        DriveFilePage page = client.list("folder-1", "o'brien", "tok");

        ArgumentCaptor<String> q = ArgumentCaptor.forClass(String.class);
        verify(gateway).list(q.capture(), eq("tok"), eq(100));
        assertThat(q.getValue())
                .contains("trashed=false")
                .contains("'folder-1' in parents")
                .contains("mimeType='" + DriveFileMeta.MIME_XLSX + "'")
                .contains("mimeType='" + DriveFileMeta.MIME_GOOGLE_SHEET + "'")
                .contains("mimeType='" + DriveFileMeta.MIME_FOLDER + "'")
                .contains("name contains 'o\\'brien'");
        assertThat(page.nextPageToken()).isEqualTo("next");
        assertThat(page.items()).hasSize(3);
        assertThat(page.items().get(0).isXlsx()).isTrue();
        assertThat(page.items().get(1).isFolder()).isTrue();
        assertThat(page.items().get(2).isGoogleSheet()).isTrue();
        assertThat(page.items().get(0).modifiedTime()).isNotNull();
    }

    @Test
    void listWithoutFolderUsesSharedWithMeRoot() throws IOException {
        when(gateway.list(anyString(), any(), anyInt())).thenReturn(new FileList());
        client.list(null, null, null);
        ArgumentCaptor<String> q = ArgumentCaptor.forClass(String.class);
        verify(gateway).list(q.capture(), eq(null), eq(100));
        assertThat(q.getValue()).contains("sharedWithMe=true").doesNotContain("name contains");
    }

    @Test
    void listRejectsFolderIdThatCouldInjectQuery() {
        assertThatThrownBy(() -> client.list("x' or name contains 'y", null, null))
                .satisfies(t -> assertThat(code(t)).isEqualTo("error.gdrive.notFound"));
        verifyNoGatewayCall();
    }

    private void verifyNoGatewayCall() {
        try {
            verify(gateway, never()).list(anyString(), any(), anyInt());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void exportWritesWorkbookAndRequestsXlsxMime() throws IOException {
        byte[] wb = workbook("Oferta");
        doAnswer(inv -> {
            ((OutputStream) inv.getArgument(2)).write(wb);
            return null;
        }).when(gateway).export(eq(FILE_ID), eq(DriveFileMeta.MIME_XLSX), any());
        Path target = tmp.resolve("out.xlsx");

        client.exportXlsx(FILE_ID, target);

        assertThat(Files.readAllBytes(target)).isEqualTo(wb);
    }

    @Test
    void downloadWritesWorkbook() throws IOException {
        byte[] wb = workbook("Wymiary");
        when(gateway.get(FILE_ID)).thenReturn(file(FILE_ID, "a.xlsx", DriveFileMeta.MIME_XLSX, (long) wb.length));
        doAnswer(inv -> {
            ((OutputStream) inv.getArgument(1)).write(wb);
            return null;
        }).when(gateway).download(eq(FILE_ID), any());
        Path target = tmp.resolve("out.xlsx");

        client.download(FILE_ID, target);

        assertThat(Files.readAllBytes(target)).isEqualTo(wb);
    }

    @Test
    void downloadOverDeclaredSizeFailsBeforeTransfer() throws IOException {
        when(gateway.get(FILE_ID)).thenReturn(file(FILE_ID, "a.xlsx", DriveFileMeta.MIME_XLSX, LIMIT + 1));

        assertThatThrownBy(() -> client.download(FILE_ID, tmp.resolve("o.xlsx")))
                .satisfies(t -> assertThat(code(t)).isEqualTo("error.gdrive.tooLarge"));
        verify(gateway, never()).download(anyString(), any());
    }

    @Test
    void exportStreamingPastLimitFailsAndRemovesPartialFile() throws IOException {
        doAnswer(inv -> {
            ((OutputStream) inv.getArgument(2)).write(new byte[(int) LIMIT + 1]);
            return null;
        }).when(gateway).export(anyString(), anyString(), any());
        Path target = tmp.resolve("o.xlsx");

        assertThatThrownBy(() -> client.exportXlsx(FILE_ID, target))
                .satisfies(t -> assertThat(code(t)).isEqualTo("error.gdrive.tooLarge"));
        assertThat(target).doesNotExist();
    }

    @Test
    void exportSizeLimitReasonFromDriveMapsToTooLarge() throws IOException {
        doThrow(httpError(403, "exportSizeLimitExceeded"))
                .when(gateway).export(anyString(), anyString(), any());

        assertThatThrownBy(() -> client.exportXlsx(FILE_ID, tmp.resolve("o.xlsx")))
                .satisfies(t -> assertThat(code(t)).isEqualTo("error.gdrive.tooLarge"));
    }

    @Test
    void forbiddenAndNotFoundAreMapped() throws IOException {
        when(gateway.get("forbidden1")).thenThrow(httpError(403, "forbidden"));
        when(gateway.get("missing1")).thenThrow(httpError(404, "notFound"));
        when(gateway.get("broken1")).thenThrow(httpError(500, "backendError"));

        assertThatThrownBy(() -> client.metadata("forbidden1"))
                .satisfies(t -> assertThat(code(t)).isEqualTo("error.gdrive.forbidden"));
        assertThatThrownBy(() -> client.metadata("missing1"))
                .satisfies(t -> assertThat(code(t)).isEqualTo("error.gdrive.notFound"));
        assertThatThrownBy(() -> client.metadata("broken1"))
                .satisfies(t -> assertThat(code(t)).isEqualTo("error.gdrive.unavailable"));
    }

    @Test
    void notAZipOrWithoutExpectedSheetIsNotWorkbook() throws IOException {
        doAnswer(inv -> {
            ((OutputStream) inv.getArgument(2)).write("plain text".getBytes(StandardCharsets.UTF_8));
            return null;
        }).when(gateway).export(eq("plain1"), anyString(), any());
        byte[] other = workbook("Inne");
        doAnswer(inv -> {
            ((OutputStream) inv.getArgument(2)).write(other);
            return null;
        }).when(gateway).export(eq("other1"), anyString(), any());

        assertThatThrownBy(() -> client.exportXlsx("plain1", tmp.resolve("a.xlsx")))
                .satisfies(t -> assertThat(code(t)).isEqualTo("error.gdrive.notWorkbook"));
        assertThatThrownBy(() -> client.exportXlsx("other1", tmp.resolve("b.xlsx")))
                .satisfies(t -> assertThat(code(t)).isEqualTo("error.gdrive.notWorkbook"));
        assertThat(tmp.resolve("a.xlsx")).doesNotExist();
    }

    @Test
    void googleSheetIsExportedAndXlsxIsDownloadedByFetchWorkbook() throws IOException {
        byte[] wb = workbook("Oferta");
        when(gateway.get("sheet1")).thenReturn(file("sheet1", "S", DriveFileMeta.MIME_GOOGLE_SHEET, null));
        when(gateway.get("xlsx1")).thenReturn(file("xlsx1", "X.xlsx", DriveFileMeta.MIME_XLSX, (long) wb.length));
        doAnswer(inv -> {
            ((OutputStream) inv.getArgument(2)).write(wb);
            return null;
        }).when(gateway).export(eq("sheet1"), anyString(), any());
        doAnswer(inv -> {
            ((OutputStream) inv.getArgument(1)).write(wb);
            return null;
        }).when(gateway).download(eq("xlsx1"), any());

        client.fetchWorkbook("sheet1", tmp.resolve("1.xlsx"));
        client.fetchWorkbook("xlsx1", tmp.resolve("2.xlsx"));

        verify(gateway).export(eq("sheet1"), eq(DriveFileMeta.MIME_XLSX), any());
        verify(gateway).download(eq("xlsx1"), any());
    }

    @Test
    void copyForPurchaseReturnsImageBytes() throws IOException {
        when(gateway.get(FILE_ID)).thenReturn(file(FILE_ID, "bill.png", "image/png", 3L));
        doAnswer(inv -> {
            ((OutputStream) inv.getArgument(1)).write(new byte[] {1, 2, 3});
            return null;
        }).when(gateway).download(eq(FILE_ID), any());

        DriveFileCopy copy = client.copyForPurchase(FILE_ID);

        assertThat(copy.mimeType()).isEqualTo("image/png");
        assertThat(copy.content()).containsExactly(1, 2, 3);
    }

    @Test
    void copyForPurchaseRejectsWrongMimeAndOversize() throws IOException {
        when(gateway.get("doc1")).thenReturn(file("doc1", "a.docx", "application/msword", 5L));
        when(gateway.get("big1")).thenReturn(file("big1", "b.pdf", "application/pdf", LIMIT + 1));

        assertThatThrownBy(() -> client.copyForPurchase("doc1"))
                .satisfies(t -> assertThat(code(t)).isEqualTo("error.gdrive.unsupportedType"));
        assertThatThrownBy(() -> client.copyForPurchase("big1"))
                .satisfies(t -> assertThat(code(t)).isEqualTo("error.gdrive.tooLarge"));
        verify(gateway, never()).download(anyString(), any());
    }

    @Test
    void disabledClientAnswersNotConfigured() {
        DisabledDriveClient disabled = new DisabledDriveClient();
        assertThatThrownBy(() -> disabled.list(null, null, null))
                .satisfies(t -> assertThat(code(t)).isEqualTo("error.gdrive.notConfigured"));
        assertThatThrownBy(() -> disabled.copyForPurchase("x"))
                .satisfies(t -> assertThat(code(t)).isEqualTo("error.gdrive.notConfigured"));
    }

    @Test
    void stubClientWithoutFixturesListsNothingAndReportsNotFound() {
        StubDriveClient stub = new StubDriveClient();
        assertThat(stub.serviceAccountEmail()).isEqualTo(StubDriveClient.STUB_EMAIL);
        assertThat(stub.copyForPurchase("any").mimeType()).isEqualTo("image/png");
        assertThatThrownBy(() -> stub.metadata("stub-missing"))
                .satisfies(t -> assertThat(code(t)).isEqualTo("error.gdrive.notFound"));
    }
}
