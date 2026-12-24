package com.foremen.service.document.check;

import java.io.ByteArrayOutputStream;
import java.util.Optional;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;

import com.foremen.dao.DocumentContentCheckDao;
import com.foremen.dao.DocumentMediaDao;
import com.foremen.dao.model.ContentCheckMethod;
import com.foremen.dao.model.ContentCheckVerdict;
import com.foremen.dao.model.DocumentContentCheckEntity;
import com.foremen.dao.model.DocumentVersionEntity;
import com.foremen.dao.model.DocumentVersionKind;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.SignableDocumentEntity;
import com.foremen.dao.model.UserEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.document.DocumentNotificationEvent;
import com.foremen.service.document.DocumentVersionService;
import com.foremen.service.image.ImageStorage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * FOR-05-08 Round 11 item 6: the content check of an uploaded signed file. The model is a mock; no
 * real model call is made.
 */
class DocumentContentCheckServiceTest {

    private static final String CONTRACT = "Umowa o roboty wykonczeniowe zawarta w Warszawie pomiedzy "
            + "Wykonawca a Zamawiajacym. Przedmiotem umowy jest remont lokalu numer 32 przy ulicy "
            + "Karola Taylora 15. Wynagrodzenie netto wynosi 45000 zlotych. Termin rozpoczecia prac to "
            + "pierwszy lutego, termin zakonczenia to trzydziesty kwietnia.";

    private DocumentVersionService versionService;
    private ImageStorage storage;
    private ContentComparer comparer;
    private DocumentContentCheckDao checkDao;
    private ApplicationEventPublisher events;
    private SignableDocumentEntity doc;

    @BeforeEach
    void setUp() {
        versionService = mock(DocumentVersionService.class);
        storage = mock(ImageStorage.class);
        comparer = mock(ContentComparer.class);
        checkDao = mock(DocumentContentCheckDao.class);
        events = mock(ApplicationEventPublisher.class);
        when(checkDao.save(any(DocumentContentCheckEntity.class))).thenAnswer(i -> i.getArgument(0));
        doc = new SignableDocumentEntity();
        doc.setId(3L);
        ProjectEntity project = new ProjectEntity();
        project.setId(9L);
        doc.setProject(project);
        UserEntity owner = new UserEntity();
        owner.setId(21L);
        doc.setCreatedByUser(owner);
    }

    private DocumentContentCheckService service(boolean block, boolean ai) {
        return new DocumentContentCheckService(versionService, storage, comparer,
                new ContentCheckSettings(block, true, ai), checkDao, mock(DocumentMediaDao.class), events);
    }

    @Test
    @DisplayName("same bytes: MATCH by checksum, the model is not called")
    void checksumMatch() {
        byte[] pdf = pdf(CONTRACT);
        DocumentContentCheckService.Outcome outcome = service(false, true).compareBytes(pdf, "application/pdf",
                pdf, "application/pdf");
        assertThat(outcome.verdict()).isEqualTo(ContentCheckVerdict.MATCH);
        assertThat(outcome.method()).isEqualTo(ContentCheckMethod.CHECKSUM);
        verifyNoInteractions(comparer);
    }

    @Test
    @DisplayName("same text with a signature line added: MATCH by text, the model is not called")
    void textMatch() {
        DocumentContentCheckService.Outcome outcome = service(false, true).compareBytes(
                pdf(CONTRACT), "application/pdf", pdf(CONTRACT + " Podpisano Jan Kowalski"), "application/pdf");
        assertThat(outcome.verdict()).isEqualTo(ContentCheckVerdict.MATCH);
        assertThat(outcome.method()).isEqualTo(ContentCheckMethod.TEXT);
        verifyNoInteractions(comparer);
    }

    @Test
    @DisplayName("a scan goes to the model; its MISMATCH and differences are returned")
    void scanGoesToModel() {
        when(comparer.available()).thenReturn(true);
        when(comparer.compare(any(), anyString(), any(), anyString())).thenReturn(
                new ContentComparer.Answer(ContentCheckVerdict.MISMATCH, "Kwota 45000 zmieniona na 40000", "gemini-x"));
        DocumentContentCheckService.Outcome outcome = service(false, true).compareBytes(
                pdf(CONTRACT), "application/pdf", new byte[] {1, 2, 3}, "image/jpeg");
        assertThat(outcome.verdict()).isEqualTo(ContentCheckVerdict.MISMATCH);
        assertThat(outcome.method()).isEqualTo(ContentCheckMethod.AI);
        assertThat(outcome.differences()).contains("40000");
        assertThat(outcome.model()).isEqualTo("gemini-x");
    }

    @Test
    @DisplayName("a failing model gives UNCERTAIN, never an exception")
    void modelFailureIsUncertain() {
        when(comparer.available()).thenReturn(true);
        when(comparer.compare(any(), anyString(), any(), anyString())).thenThrow(new IllegalStateException("down"));
        DocumentContentCheckService.Outcome outcome = service(false, true).compareBytes(
                pdf(CONTRACT), "application/pdf", new byte[] {1}, "image/png");
        assertThat(outcome.verdict()).isEqualTo(ContentCheckVerdict.UNCERTAIN);
    }

    @Test
    @DisplayName("model switched off: very different text is a MISMATCH by text")
    void textMismatchWithoutModel() {
        DocumentContentCheckService.Outcome outcome = service(false, false).compareBytes(
                pdf(CONTRACT), "application/pdf",
                pdf("Zupelnie inny dokument o sprzedazy samochodu osobowego marki Fiat rocznik dwa tysiace "
                        + "dwadziescia za kwote piec tysiecy zlotych platne gotowka przy odbiorze w Krakowie"),
                "application/pdf");
        assertThat(outcome.verdict()).isEqualTo(ContentCheckVerdict.MISMATCH);
        assertThat(outcome.method()).isEqualTo(ContentCheckMethod.TEXT);
        verify(comparer, never()).compare(any(), anyString(), any(), anyString());
    }

    @Test
    @DisplayName("default: a MISMATCH is stored and warns the owner, and does not block")
    void mismatchWarnsOwner() {
        DocumentContentCheckService svc = service(false, true);
        DocumentContentCheckService.Outcome mismatch = new DocumentContentCheckService.Outcome(
                ContentCheckVerdict.MISMATCH, ContentCheckMethod.AI, "diff", "m");

        assertThatCode(() -> svc.assertNotBlocked(mismatch)).doesNotThrowAnyException();
        svc.record(doc, null, mismatch);

        ArgumentCaptor<Object> event = ArgumentCaptor.forClass(Object.class);
        verify(events).publishEvent(event.capture());
        DocumentNotificationEvent e = (DocumentNotificationEvent) event.getValue();
        assertThat(e.trigger()).isEqualTo(DocumentNotificationEvent.Trigger.DOCUMENT_CONTENT_MISMATCH);
        assertThat(e.recipientUserIds()).containsExactly(21L);
        verify(checkDao).save(any(DocumentContentCheckEntity.class));
    }

    @Test
    @DisplayName("a MATCH is stored without a notification")
    void matchIsQuiet() {
        service(false, true).record(doc, null, new DocumentContentCheckService.Outcome(
                ContentCheckVerdict.MATCH, ContentCheckMethod.CHECKSUM, null, null));
        verify(checkDao).save(any(DocumentContentCheckEntity.class));
        verifyNoInteractions(events);
    }

    @Test
    @DisplayName("block switch on: a MISMATCH is rejected with 409")
    void blockSwitch() {
        DocumentContentCheckService.Outcome mismatch = new DocumentContentCheckService.Outcome(
                ContentCheckVerdict.MISMATCH, ContentCheckMethod.AI, null, null);
        assertThatThrownBy(() -> service(true, true).assertNotBlocked(mismatch))
                .isInstanceOf(ForemenApiException.class)
                .satisfies(ex -> {
                    assertThat(((ForemenApiException) ex).getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(((ForemenApiException) ex).getMessageCode())
                            .isEqualTo("error.document.content.mismatch");
                });
    }

    @Test
    @DisplayName("compare reads the latest version from storage")
    void compareUsesLatestVersion() {
        byte[] previous = pdf(CONTRACT);
        DocumentVersionEntity latest = new DocumentVersionEntity();
        latest.setKind(DocumentVersionKind.SIGNED_VERSION);
        latest.setStorageUri("document-media/v1.pdf");
        latest.setContentType("application/pdf");
        when(versionService.latest(doc)).thenReturn(Optional.of(latest));
        when(storage.isConfigured()).thenReturn(true);
        when(storage.readObject("document-media/v1.pdf")).thenReturn(previous);

        DocumentContentCheckService.Outcome outcome = service(false, true).compare(doc, previous, "application/pdf");

        assertThat(outcome.verdict()).isEqualTo(ContentCheckVerdict.MATCH);
        verify(storage).readObject("document-media/v1.pdf");
    }

    @Test
    @DisplayName("model answer parsing is defensive")
    void parse() {
        assertThat(GeminiContentComparer.parse("```json\n{\"verdict\":\"match\",\"differences\":\"\"}\n```", "m")
                .verdict()).isEqualTo(ContentCheckVerdict.MATCH);
        assertThat(GeminiContentComparer.parse("{\"verdict\":\"MISMATCH\",\"differences\":[\"a\"]}", "m")
                .differences()).contains("a");
        assertThat(GeminiContentComparer.parse("not json", "m").verdict()).isEqualTo(ContentCheckVerdict.UNCERTAIN);
        assertThat(GeminiContentComparer.parse("{\"verdict\":\"MAYBE\"}", "m").verdict())
                .isEqualTo(ContentCheckVerdict.UNCERTAIN);
        assertThat(GeminiContentComparer.parse(null, "m").verdict()).isEqualTo(ContentCheckVerdict.UNCERTAIN);
    }

    @Test
    @DisplayName("text coverage counts repeated words")
    void coverage() {
        assertThat(TextCoverage.coverage("a b c d", "a b c d e")).isEqualTo(1.0);
        assertThat(TextCoverage.coverage("a a b b", "a b")).isEqualTo(0.5);
        assertThat(TextCoverage.coverage("", "x")).isEqualTo(1.0);
    }

    /** A one-page PDF with the text wrapped into lines. */
    private static byte[] pdf(String text) {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            document.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(document, page)) {
                cs.beginText();
                cs.setFont(PDType1Font.HELVETICA, 10);
                cs.newLineAtOffset(40, 740);
                StringBuilder line = new StringBuilder();
                for (String word : text.split(" ")) {
                    if (line.length() + word.length() > 80) {
                        cs.showText(line.toString().trim());
                        cs.newLineAtOffset(0, -14);
                        line.setLength(0);
                    }
                    line.append(word).append(' ');
                }
                cs.showText(line.toString().trim());
                cs.endText();
            }
            document.save(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
