package com.foremen.service.procurement;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * FOR-11-07b bug-report R6 #26 — the text of an uploaded file the model cannot read as it is: plain text / CSV / JSON
 * / RTF, and the office formats that are zipped XML (docx, xlsx, pptx, odt, ods, odp). No extra library: the XML
 * parts are read from the zip and their tags are dropped. Returns {@code null} for a format it does not know.
 */
final class OfficeText {

    /** Total characters taken from a file. */
    private static final int MAX_CHARS = 60_000;

    private OfficeText() {
    }

    static String extract(String fileName, String mimeType, byte[] bytes) {
        String name = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        String type = mimeType == null ? "" : mimeType.toLowerCase(Locale.ROOT);
        if (type.startsWith("text/") || type.contains("json") || type.contains("csv") || type.contains("rtf")
                || name.matches(".*\\.(txt|csv|tsv|json|md|rtf|xml)$")) {
            String text = new String(bytes, StandardCharsets.UTF_8);
            if (name.endsWith(".rtf") || type.contains("rtf")) {
                text = text.replaceAll("\\\\[a-z]+-?\\d* ?|[{}]", " ");
            }
            return limit(text);
        }
        if (name.matches(".*\\.(docx|xlsx|pptx|odt|ods|odp)$") || type.contains("officedocument")
                || type.contains("opendocument")) {
            return limit(zippedXmlText(bytes));
        }
        return null;
    }

    /** The text of the document parts of a zipped office file, in archive order. */
    static String zippedXmlText(byte[] bytes) {
        StringBuilder out = new StringBuilder();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null && out.length() < MAX_CHARS) {
                String part = entry.getName();
                boolean wanted = part.equals("word/document.xml") || part.equals("xl/sharedStrings.xml")
                        || part.matches("xl/worksheets/sheet\\d+\\.xml") || part.matches("ppt/slides/slide\\d+\\.xml")
                        || part.equals("content.xml");
                if (!wanted) {
                    continue;
                }
                String xml = new String(readLimited(zip, 5_000_000), StandardCharsets.UTF_8);
                String text = xml.replaceAll("<(w:p|a:p|text:p|row)[ >/]", "\n<$1 ")
                        .replaceAll("<[^>]+>", " ")
                        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                        .replaceAll("[ \\t\\x0B\\f\\r]+", " ")
                        .replaceAll("\\n\\s*\\n+", "\n");
                out.append(text.trim()).append('\n');
            }
        } catch (IOException ex) {
            return null;
        }
        return out.length() == 0 ? null : out.toString();
    }

    private static byte[] readLimited(ZipInputStream zip, int max) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int read;
        while ((read = zip.read(chunk)) > 0 && buffer.size() < max) {
            buffer.write(chunk, 0, read);
        }
        return buffer.toByteArray();
    }

    private static String limit(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        return trimmed.length() > MAX_CHARS ? trimmed.substring(0, MAX_CHARS) : trimmed;
    }
}
