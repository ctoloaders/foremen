package com.foremen.service.document.pdf;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

/**
 * FOR-05-08 bug-report Round 1 #1: stamps tablet signature images into the party signature fields
 * of a frozen signing PDF.
 *
 * <p>A party field is found by its label text, the convention every seeded template uses:
 * "(data i podpis Wykonawcy)" for the executor and "(data i podpis Zamawiającego)" for the client
 * (plus the RU equivalents). The last occurrence of a label in the document wins (the signature
 * block closes the document). The image is drawn on the dotted line right above the label, and the
 * signing date ({@code dd.MM.yyyy}) under the label. Several signers of one party are placed side
 * by side. A stamp whose label is not found, or whose image cannot be decoded, is skipped.
 *
 * <p>Pure: bytes in, bytes out. The input PDF is never modified.
 */
public final class PdfSignatureStamper {

    /** The party a signature belongs to, which selects the field it is stamped into. */
    public enum Party { EXECUTOR, CLIENT }

    /**
     * One signature to stamp.
     *
     * @param party    the party field to stamp into
     * @param image    the PNG / JPEG signature image
     * @param signedOn the signing date printed under the label; {@code null} prints none
     */
    public record Stamp(Party party, byte[] image, LocalDate signedOn, Placement placement) {

        /** A stamp for the default party field. */
        public Stamp(Party party, byte[] image, LocalDate signedOn) {
            this(party, image, signedOn, null);
        }
    }

    /**
     * Where the signer put the initials (Round 11 item 5): 1-based page, left edge and top edge as
     * fractions of the page width and height (top-left origin), and the box width as a fraction of
     * the page width.
     */
    public record Placement(int page, double x, double y, double width) {
    }

    /**
     * The place the initials of {@code party} would take by default, as a normalized placement the
     * signer can move. Falls back to the bottom of the last page when the party field is not found.
     */
    public static Placement suggestPlacement(byte[] pdf, Party party) {
        try (PDDocument document = PDDocument.load(pdf)) {
            int last = Math.max(document.getNumberOfPages(), 1);
            Field field = findFields(document).get(party);
            if (field == null) {
                return new Placement(last, party == Party.CLIENT ? 0.55 : 0.1, 0.86, 0.3);
            }
            PDRectangle box = document.getPage(field.pageIndex).getCropBox();
            float x0 = field.lineBaseline != null ? field.lineX0 : field.labelX0;
            float x1 = field.lineBaseline != null ? field.lineX1 : field.labelX1;
            float baseline = field.lineBaseline != null ? field.lineBaseline : field.labelBaseline;
            double width = Math.min(MAX_IMAGE_WIDTH, Math.max(x1 - x0, 40f)) / box.getWidth();
            double y = Math.max(baseline - MAX_IMAGE_HEIGHT, 0f) / box.getHeight();
            return new Placement(field.pageIndex + 1, Math.max(x0 / box.getWidth(), 0), y, width);
        } catch (IOException | RuntimeException e) {
            return new Placement(1, 0.55, 0.86, 0.3);
        }
    }

    private static void drawPlaced(PDDocument document, Stamp stamp) throws IOException {
        PDImageXObject image = toImage(document, stamp.image());
        if (image == null || image.getWidth() <= 0 || image.getHeight() <= 0) {
            return;
        }
        Placement p = stamp.placement();
        int pageIndex = Math.min(Math.max(p.page() - 1, 0), document.getNumberOfPages() - 1);
        PDPage page = document.getPage(pageIndex);
        PDRectangle box = page.getCropBox();
        double fraction = Math.min(Math.max(p.width(), 0.05), 1.0);
        float w = (float) (fraction * box.getWidth());
        float h = w * image.getHeight() / image.getWidth();
        float x = box.getLowerLeftX() + (float) (Math.min(Math.max(p.x(), 0), 1) * box.getWidth());
        x = Math.min(x, box.getLowerLeftX() + box.getWidth() - w);
        float yTop = (float) (Math.min(Math.max(p.y(), 0), 1) * box.getHeight());
        float y = box.getLowerLeftY() + box.getHeight() - yTop - h;
        y = Math.max(y, box.getLowerLeftY());
        try (PDPageContentStream cs = new PDPageContentStream(
                document, page, PDPageContentStream.AppendMode.APPEND, true, true)) {
            cs.drawImage(image, x, y, w, h);
            if (stamp.signedOn() != null) {
                cs.beginText();
                cs.setFont(PDType1Font.HELVETICA, DATE_FONT_SIZE);
                cs.newLineAtOffset(x, Math.max(y - DATE_FONT_SIZE - 1f, box.getLowerLeftY()));
                cs.showText(DATE.format(stamp.signedOn()));
                cs.endText();
            }
        }
    }

    /** Labels (whitespace-insensitive) per party. */
    static final Map<Party, List<String>> LABELS = Map.of(
            Party.EXECUTOR, List.of("podpis Wykonawcy", "подпись Исполнителя"),
            Party.CLIENT, List.of("podpis Zamawiającego", "подпись Заказчика"));

    static final float MAX_IMAGE_HEIGHT = 36f;
    static final float MAX_IMAGE_WIDTH = 130f;
    static final float GAP = 4f;
    static final float DATE_FONT_SIZE = 7f;
    private static final int MIN_DOTS = 10;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.ROOT);

    private PdfSignatureStamper() {
    }

    /**
     * Returns a copy of {@code pdf} with the stamps drawn into their party fields.
     *
     * @param pdf    the frozen PDF bytes
     * @param stamps the signatures to draw
     * @return the stamped PDF bytes
     * @throws IOException when the PDF cannot be parsed or written
     */
    public static byte[] stamp(byte[] pdf, List<Stamp> stamps) throws IOException {
        try (PDDocument document = PDDocument.load(pdf)) {
            Map<Party, Field> fields = findFields(document);
            Map<Party, List<Stamp>> byParty = new EnumMap<>(Party.class);
            for (Stamp s : stamps) {
                if (s != null && s.image() != null && s.placement() != null) {
                    drawPlaced(document, s);
                    continue;
                }
                if (s != null && s.party() != null && s.image() != null && fields.containsKey(s.party())) {
                    byParty.computeIfAbsent(s.party(), p -> new ArrayList<>()).add(s);
                }
            }
            for (Map.Entry<Party, List<Stamp>> e : byParty.entrySet()) {
                draw(document, fields.get(e.getKey()), e.getValue());
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    /** Package-private for tests: the located field of each party found in the PDF. */
    static Map<Party, Field> findFields(PDDocument document) throws IOException {
        FieldFinder finder = new FieldFinder();
        finder.setSortByPosition(true);
        finder.getText(document);
        return finder.fields;
    }

    private static void draw(PDDocument document, Field field, List<Stamp> stamps) throws IOException {
        PDPage page = document.getPage(field.pageIndex);
        PDRectangle box = page.getCropBox();
        float pageHeight = box.getHeight();
        // Top-down baselines (PDFBox text space) → PDF user space (bottom-up).
        float labelBaseline = box.getLowerLeftY() + pageHeight - field.labelBaseline;
        float lineBaseline = field.lineBaseline != null
                ? box.getLowerLeftY() + pageHeight - field.lineBaseline
                : labelBaseline + field.labelHeight * 1.4f;
        float x0 = field.lineBaseline != null ? field.lineX0 : field.labelX0;
        float x1 = field.lineBaseline != null ? field.lineX1 : field.labelX1;
        float centerX = (x0 + x1) / 2f;
        float maxGroupWidth = Math.max(x1 - x0, field.labelX1 - field.labelX0);

        // Vertical band: from just under the label baseline up to the nearest text above the line
        // (frozen documents leave no blank room, so the signature covers the dots + label like a
        // real one, but never the paragraph above).
        float bottom = labelBaseline - 2f;
        float ceiling = field.ceiling != null
                ? box.getLowerLeftY() + pageHeight - field.ceiling - 1f
                : lineBaseline + MAX_IMAGE_HEIGHT;
        float top = Math.min(ceiling, bottom + MAX_IMAGE_HEIGHT);
        float bandHeight = Math.max(top - bottom, 12f);

        List<PDImageXObject> images = new ArrayList<>();
        List<float[]> sizes = new ArrayList<>();
        List<Stamp> drawn = new ArrayList<>();
        for (Stamp s : stamps) {
            PDImageXObject image = toImage(document, s.image());
            if (image == null || image.getWidth() <= 0 || image.getHeight() <= 0) {
                continue; // undecodable (e.g. WEBP) or empty: skip this stamp, keep the others
            }
            float w = image.getWidth();
            float h = image.getHeight();
            float scale = Math.min(bandHeight / h, MAX_IMAGE_WIDTH / w);
            images.add(image);
            sizes.add(new float[] {w * scale, h * scale});
            drawn.add(s);
        }
        if (images.isEmpty()) {
            return;
        }
        float total = GAP * (sizes.size() - 1);
        for (float[] size : sizes) {
            total += size[0];
        }
        // Several signers of one party share the field: shrink the group to fit it.
        float shrink = total > maxGroupWidth && maxGroupWidth > 0 ? maxGroupWidth / total : 1f;
        float x = centerX - total * shrink / 2f;

        try (PDPageContentStream cs = new PDPageContentStream(
                document, page, PDPageContentStream.AppendMode.APPEND, true, true)) {
            List<String> dates = new ArrayList<>();
            for (int i = 0; i < images.size(); i++) {
                float w = sizes.get(i)[0] * shrink;
                float h = sizes.get(i)[1] * shrink;
                cs.drawImage(images.get(i), x, bottom + (bandHeight - h) / 2f, w, h);
                x += w + GAP * shrink;
                LocalDate on = drawn.get(i).signedOn();
                if (on != null && !dates.contains(DATE.format(on))) {
                    dates.add(DATE.format(on));
                }
            }
            if (!dates.isEmpty()) {
                // The date goes on the label line, right after "(data i podpis …)".
                cs.beginText();
                cs.setFont(PDType1Font.HELVETICA, DATE_FONT_SIZE);
                cs.newLineAtOffset(field.labelX1 + 6f, labelBaseline);
                cs.showText(String.join(", ", dates));
                cs.endText();
            }
        }
    }

    /**
     * Decodes the signature and trims its blank margin (transparent or white), so the stroke fills
     * the field instead of the canvas padding. Falls back to the untrimmed image; {@code null} when
     * the bytes cannot be decoded at all.
     */
    private static PDImageXObject toImage(PDDocument document, byte[] bytes) {
        try {
            java.awt.image.BufferedImage img = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(bytes));
            if (img != null) {
                java.awt.image.BufferedImage trimmed = trim(img);
                if (trimmed != null) {
                    return org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory.createFromImage(document, trimmed);
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // fall through to PDFBox's own decoder
        }
        try {
            return PDImageXObject.createFromByteArray(document, bytes, "signature");
        } catch (IOException | RuntimeException ex) {
            return null;
        }
    }

    /** Crops to the bounding box of the ink (non-transparent, non-white pixels) plus a small margin. */
    static java.awt.image.BufferedImage trim(java.awt.image.BufferedImage img) {
        int w = img.getWidth();
        int h = img.getHeight();
        int minX = w;
        int minY = h;
        int maxX = -1;
        int maxY = -1;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int argb = img.getRGB(x, y);
                int a = (argb >>> 24) & 0xff;
                int r = (argb >> 16) & 0xff;
                int g = (argb >> 8) & 0xff;
                int b = argb & 0xff;
                boolean ink = a > 24 && (r < 235 || g < 235 || b < 235);
                if (ink) {
                    minX = Math.min(minX, x);
                    minY = Math.min(minY, y);
                    maxX = Math.max(maxX, x);
                    maxY = Math.max(maxY, y);
                }
            }
        }
        if (maxX < 0) {
            return null; // blank canvas
        }
        int pad = 4;
        minX = Math.max(0, minX - pad);
        minY = Math.max(0, minY - pad);
        maxX = Math.min(w - 1, maxX + pad);
        maxY = Math.min(h - 1, maxY + pad);
        return img.getSubimage(minX, minY, maxX - minX + 1, maxY - minY + 1);
    }

    /** A located party field: the label box and, when found, the dotted line right above it. */
    static final class Field {
        final int pageIndex;
        final float labelX0;
        final float labelX1;
        final float labelBaseline;
        final float labelHeight;
        Float lineBaseline;
        float lineX0;
        float lineX1;
        /** Top-down y of the bottom of the nearest text above the field (the image must stay below). */
        Float ceiling;

        Field(int pageIndex, float labelX0, float labelX1, float labelBaseline, float labelHeight) {
            this.pageIndex = pageIndex;
            this.labelX0 = labelX0;
            this.labelX1 = labelX1;
            this.labelBaseline = labelBaseline;
            this.labelHeight = labelHeight;
        }
    }

    /** A horizontal run of dots (a signature line) on one page, top-down baseline. */
    private record DotRun(float x0, float x1, float baseline) {
    }

    /**
     * Collects the page's glyphs (whitespace dropped, so labels match regardless of word splitting)
     * and, per page, locates the party labels and the dotted lines.
     */
    private static final class FieldFinder extends PDFTextStripper {

        private final Map<Party, Field> fields = new EnumMap<>(Party.class);
        private final StringBuilder chars = new StringBuilder();
        private final List<TextPosition> positions = new ArrayList<>();

        FieldFinder() throws IOException {
            super();
        }

        @Override
        protected void writeString(String text, List<TextPosition> textPositions) {
            for (TextPosition tp : textPositions) {
                String unicode = tp.getUnicode();
                if (unicode == null) {
                    continue;
                }
                for (int i = 0; i < unicode.length(); i++) {
                    char c = unicode.charAt(i);
                    if (!Character.isWhitespace(c)) {
                        chars.append(c);
                        positions.add(tp);
                    }
                }
            }
        }

        @Override
        protected void endPage(PDPage page) throws IOException {
            int pageIndex = getCurrentPageNo() - 1;
            List<DotRun> runs = dotRuns();
            String text = chars.toString();
            for (Map.Entry<Party, List<String>> e : LABELS.entrySet()) {
                for (String label : e.getValue()) {
                    String needle = label.replaceAll("\\s+", "");
                    int at = text.lastIndexOf(needle);
                    if (at < 0) {
                        continue;
                    }
                    TextPosition first = positions.get(at);
                    TextPosition last = positions.get(at + needle.length() - 1);
                    Field field = new Field(pageIndex, first.getXDirAdj(),
                            last.getXDirAdj() + last.getWidthDirAdj(), first.getYDirAdj(),
                            Math.max(first.getHeightDir(), 6f));
                    attachLine(field, runs);
                    attachCeiling(field);
                    fields.put(e.getKey(), field); // a later page / occurrence overrides
                }
            }
            chars.setLength(0);
            positions.clear();
            super.endPage(page);
        }

        /** Groups consecutive dots on one baseline with small gaps into runs of at least MIN_DOTS. */
        private List<DotRun> dotRuns() {
            List<DotRun> runs = new ArrayList<>();
            int count = 0;
            float x0 = 0;
            float x1 = 0;
            float base = 0;
            for (int i = 0; i < chars.length(); i++) {
                TextPosition tp = positions.get(i);
                boolean dot = chars.charAt(i) == '.' || chars.charAt(i) == '…';
                boolean continues = dot && count > 0
                        && Math.abs(tp.getYDirAdj() - base) < 1f
                        && tp.getXDirAdj() - x1 < 15f;
                if (continues) {
                    count++;
                    x1 = tp.getXDirAdj() + tp.getWidthDirAdj();
                    continue;
                }
                if (count >= MIN_DOTS) {
                    runs.add(new DotRun(x0, x1, base));
                }
                count = dot ? 1 : 0;
                if (dot) {
                    x0 = tp.getXDirAdj();
                    x1 = tp.getXDirAdj() + tp.getWidthDirAdj();
                    base = tp.getYDirAdj();
                }
            }
            if (count >= MIN_DOTS) {
                runs.add(new DotRun(x0, x1, base));
            }
            return runs;
        }

        /** Finds the lowest glyph above the dotted line (or label) that overlaps the field horizontally. */
        private void attachCeiling(Field field) {
            float ref = field.lineBaseline != null ? field.lineBaseline : field.labelBaseline - field.labelHeight;
            float x0 = field.lineBaseline != null ? Math.min(field.lineX0, field.labelX0) : field.labelX0;
            float x1 = field.lineBaseline != null ? Math.max(field.lineX1, field.labelX1) : field.labelX1;
            Float best = null;
            for (TextPosition tp : positions) {
                float base = tp.getYDirAdj();
                float gx0 = tp.getXDirAdj();
                float gx1 = gx0 + tp.getWidthDirAdj();
                boolean above = base < ref - field.labelHeight * 0.8f;
                boolean overlaps = gx0 < x1 && gx1 > x0;
                if (above && overlaps) {
                    float bottomEdge = base + tp.getHeightDir() * 0.3f;
                    if (best == null || bottomEdge > best) {
                        best = bottomEdge;
                    }
                }
            }
            field.ceiling = best;
        }

        /** Picks the closest dotted line above the label that overlaps it horizontally. */
        private static void attachLine(Field field, List<DotRun> runs) {
            DotRun best = null;
            for (DotRun run : runs) {
                float above = field.labelBaseline - run.baseline();
                boolean overlaps = run.x0() < field.labelX1 && run.x1() > field.labelX0;
                if (above > 0 && above < field.labelHeight * 4f && overlaps
                        && (best == null || run.baseline() > best.baseline())) {
                    best = run;
                }
            }
            if (best != null) {
                field.lineBaseline = best.baseline();
                field.lineX0 = best.x0();
                field.lineX1 = best.x1();
            }
        }
    }
}
