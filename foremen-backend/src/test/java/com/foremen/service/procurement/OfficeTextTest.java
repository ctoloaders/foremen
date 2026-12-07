package com.foremen.service.procurement;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;

/** FOR-11-07b bug-report R6 #26: text of uploaded product files. */
class OfficeTextTest {

    private static byte[] zip(String part, String xml) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zip.write("<Types/>".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry(part));
            zip.write(xml.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return out.toByteArray();
    }

    @Test
    void readsTheTextOfADocx() throws Exception {
        byte[] docx = zip("word/document.xml", "<w:document><w:body><w:p><w:r><w:t>Geberit Sigma20</w:t></w:r></w:p>"
                + "<w:p><w:r><w:t>Cena 288,98 zł &amp; dostawa</w:t></w:r></w:p></w:body></w:document>");
        String text = OfficeText.extract("oferta.docx", null, docx);
        assertThat(text).contains("Geberit Sigma20").contains("Cena 288,98 zł & dostawa");
    }

    @Test
    void readsTheSharedStringsOfAnXlsx() throws Exception {
        byte[] xlsx = zip("xl/sharedStrings.xml", "<sst><si><t>Przycisk</t></si><si><t>199,00</t></si></sst>");
        assertThat(OfficeText.extract("cennik.xlsx", null, xlsx)).contains("Przycisk").contains("199,00");
    }

    @Test
    void plainTextAsItIsAndUnknownFormatsAreNull() {
        assertThat(OfficeText.extract("note.txt", "text/plain", "Sigma01 biały".getBytes(StandardCharsets.UTF_8)))
                .isEqualTo("Sigma01 biały");
        assertThat(OfficeText.extract("archive.7z", "application/x-7z-compressed", new byte[] {1, 2, 3})).isNull();
    }
}
