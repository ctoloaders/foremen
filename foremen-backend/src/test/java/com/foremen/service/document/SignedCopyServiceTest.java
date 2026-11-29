package com.foremen.service.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.multipart.MultipartFile;

import com.foremen.dao.model.DocumentSignatureEntity;
import com.foremen.dao.model.DocumentStatus;
import com.foremen.dao.model.SignableDocumentEntity;
import com.foremen.dao.model.SignatureMethod;
import com.foremen.dao.model.SignatureStatus;
import com.foremen.service.document.pdf.PdfSignatureStamper;
import com.foremen.service.image.ImageStorage;

/** FOR-05-08 bug-report Round 1 #1: the signed copy is built from tablet signatures only, cached by fingerprint. */
class SignedCopyServiceTest {

    private static final String FROZEN_KEY = "signable-documents/frozen.pdf";

    private ImageStorage storage;
    private SignedCopyService service;
    private SignableDocumentEntity doc;

    @BeforeEach
    void setUp() throws IOException {
        storage = mock(ImageStorage.class);
        when(storage.isConfigured()).thenReturn(true);
        byte[] frozen = PdfSignatureStamperTest.render(
                "<table><tbody><tr><td>....................<br/>(data i podpis Wykonawcy)"
                + "</td><td>....................<br/>(data i podpis Zamawiającego)</td></tr></tbody></table>");
        when(storage.readObject(FROZEN_KEY)).thenReturn(frozen);
        when(storage.readObject(eq("media/sig.png"))).thenReturn(png());
        when(storage.storeObject(any(MultipartFile.class), anyString())).thenReturn("signable-documents/copy-1.pdf");
        service = new SignedCopyService(storage);

        doc = new SignableDocumentEntity();
        doc.setId(3L);
        doc.setStatus(DocumentStatus.PENDING_SIGNATURES);
        doc.setDocumentUri(FROZEN_KEY);
        doc.setContentHash("hash");
        doc.setSignatures(new ArrayList<>());
    }

    @Test
    @DisplayName("a SIGNED tablet signature builds a copy; the frozen PDF and hash stay untouched")
    void buildsCopy() {
        doc.getSignatures().add(signature(6L, "MANAGER", SignatureMethod.TABLET_INITIALS, SignatureStatus.SIGNED));
        doc.getSignatures().add(signature(5L, "CLIENT", SignatureMethod.TABLET_INITIALS, SignatureStatus.PENDING));

        assertThat(service.refresh(doc)).isEqualTo("signable-documents/copy-1.pdf");
        assertThat(doc.getSignedCopyUri()).isEqualTo("signable-documents/copy-1.pdf");
        assertThat(doc.getSignedCopyKey()).isEqualTo("6");
        assertThat(doc.getDocumentUri()).isEqualTo(FROZEN_KEY);
        assertThat(doc.getContentHash()).isEqualTo("hash");
    }

    @Test
    @DisplayName("an up-to-date copy is reused; a new tablet signature rebuilds it")
    void reusesAndRebuilds() {
        doc.getSignatures().add(signature(6L, "MANAGER", SignatureMethod.TABLET_INITIALS, SignatureStatus.SIGNED));
        service.refresh(doc);
        service.refresh(doc);
        verify(storage, times(1)).storeObject(any(MultipartFile.class), anyString());

        doc.getSignatures().add(signature(5L, "CLIENT", SignatureMethod.TABLET_INITIALS, SignatureStatus.SIGNED));
        service.refresh(doc);
        verify(storage, times(2)).storeObject(any(MultipartFile.class), anyString());
        assertThat(doc.getSignedCopyKey()).isEqualTo("5,6");
    }

    @Test
    @DisplayName("no copy without a SIGNED tablet signature (PRINT / ONLINE are not stamped) or while DRAFT")
    void noCopy() {
        doc.getSignatures().add(signature(7L, "CLIENT", SignatureMethod.PRINT, SignatureStatus.SIGNED));
        doc.getSignatures().add(signature(8L, "MANAGER", SignatureMethod.ONLINE, SignatureStatus.SIGNED));
        assertThat(service.refresh(doc)).isNull();

        doc.getSignatures().add(signature(6L, "MANAGER", SignatureMethod.TABLET_INITIALS, SignatureStatus.SIGNED));
        doc.setStatus(DocumentStatus.DRAFT);
        assertThat(service.refresh(doc)).isNull();
        verify(storage, never()).storeObject(any(MultipartFile.class), anyString());
    }

    @Test
    @DisplayName("a storage failure never throws and keeps the previous copy")
    void failureFallsBack() {
        doc.getSignatures().add(signature(6L, "MANAGER", SignatureMethod.TABLET_INITIALS, SignatureStatus.SIGNED));
        doc.setSignedCopyUri("old-copy.pdf");
        doc.setSignedCopyKey("1");
        when(storage.readObject(FROZEN_KEY)).thenThrow(new IllegalStateException("gcs down"));
        assertThat(service.refresh(doc)).isEqualTo("old-copy.pdf");
        assertThat(doc.getSignedCopyKey()).isEqualTo("1");
    }

    @Test
    @DisplayName("CLIENT signs the client field; any other role the executor field")
    void partyMapping() {
        assertThat(SignedCopyService.partyOf(signature(1L, "CLIENT", SignatureMethod.TABLET_INITIALS,
                SignatureStatus.SIGNED))).isEqualTo(PdfSignatureStamper.Party.CLIENT);
        assertThat(SignedCopyService.partyOf(signature(2L, "MANAGER", SignatureMethod.TABLET_INITIALS,
                SignatureStatus.SIGNED))).isEqualTo(PdfSignatureStamper.Party.EXECUTOR);
        assertThat(SignedCopyService.partyOf(signature(3L, null, SignatureMethod.TABLET_INITIALS,
                SignatureStatus.SIGNED))).isEqualTo(PdfSignatureStamper.Party.EXECUTOR);
    }

    private static DocumentSignatureEntity signature(Long id, String role, SignatureMethod method,
                                                     SignatureStatus status) {
        DocumentSignatureEntity s = new DocumentSignatureEntity();
        s.setId(id);
        s.setSignerRole(role);
        s.setMethod(method);
        s.setStatus(status);
        if (status == SignatureStatus.SIGNED) {
            s.setSignedAt(LocalDateTime.of(2026, 11, 29, 12, 0));
            s.setEvidenceUri("media/sig.png");
        }
        return s;
    }

    private static byte[] png() {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(new BufferedImage(100, 40, BufferedImage.TYPE_INT_ARGB), "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
