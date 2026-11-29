package com.foremen.service.document;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Color;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import javax.imageio.ImageIO;

import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.util.Matrix;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.foremen.service.document.pdf.OpenHtmlPdfRenderer;
import com.foremen.service.document.pdf.PdfSignatureStamper;
import com.foremen.service.document.pdf.PdfSignatureStamper.Party;
import com.foremen.service.document.pdf.PdfSignatureStamper.Stamp;

/**
 * FOR-05-08 bug-report Round 1 #1: the stamper draws each tablet signature into its party field of
 * a PDF rendered the same way as a frozen signing document (the seeded signature table).
 */
class PdfSignatureStamperTest {

    /** The signature block every seeded template ends with (changesets 160 / 281). */
    private static final String SIGNATURE_BLOCK =
            "<p>2. Aneks wchodzi w życie z dniem jego podpisania przez obie Strony.</p>"
            + "<table><tbody><tr>"
            + "<td>..........................................................<br/>(data i podpis Wykonawcy)</td>"
            + "<td>..........................................................<br/>(data i podpis Zamawiającego)</td>"
            + "</tr></tbody></table>";

    @Test
    @DisplayName("executor and client images land in their own field, on the dotted line, with the date")
    void stampsBothParties() throws IOException {
        byte[] frozen = render(SIGNATURE_BLOCK);
        byte[] before = frozen.clone();
        byte[] out = PdfSignatureStamper.stamp(frozen, List.of(
                new Stamp(Party.EXECUTOR, png(200, 80), LocalDate.of(2026, 11, 29)),
                new Stamp(Party.CLIENT, png(200, 80), LocalDate.of(2026, 11, 30))));

        try (PDDocument doc = PDDocument.load(out)) {
            List<Point2D.Float> images = imagePositions(doc.getPage(0));
            assertThat(images).hasSize(2);
            float half = doc.getPage(0).getCropBox().getWidth() / 2f;
            // executor = left column, client = right column
            assertThat(images).anySatisfy(p -> assertThat(p.x).isLessThan(half));
            assertThat(images).anySatisfy(p -> assertThat(p.x).isGreaterThan(half));
            String text = new PDFTextStripper().getText(doc);
            assertThat(text).contains("29.11.2026").contains("30.11.2026");
        }
        // the input bytes are never modified
        assertThat(frozen).isEqualTo(before);
    }

    @Test
    @DisplayName("plain-text templates (labels stacked, changeset 160): each party gets its own line")
    void stackedPlainTextLayout() throws IOException {
        String body = "Umowa wchodzi w życie z dniem podpisania.\n \n"
                + "..........................................................\n(data i podpis Wykonawcy)\n"
                + "  ..........................................................\n(data i podpis Zamawiającego)";
        byte[] out = PdfSignatureStamper.stamp(render(body), List.of(
                new Stamp(Party.EXECUTOR, png(200, 80), LocalDate.of(2026, 11, 29)),
                new Stamp(Party.CLIENT, png(200, 80), LocalDate.of(2026, 11, 29))));
        try (PDDocument doc = PDDocument.load(out)) {
            List<Point2D.Float> images = imagePositions(doc.getPage(0));
            assertThat(images).hasSize(2);
            // executor above client (PDF y grows upwards)
            assertThat(images.get(0).y).isGreaterThan(images.get(1).y);
        }
    }

    @Test
    @DisplayName("only the executor signed: one image, the client field stays empty")
    void stampsOneParty() throws IOException {
        byte[] out = PdfSignatureStamper.stamp(render(SIGNATURE_BLOCK),
                List.of(new Stamp(Party.EXECUTOR, png(120, 60), LocalDate.of(2026, 11, 29))));
        try (PDDocument doc = PDDocument.load(out)) {
            List<Point2D.Float> images = imagePositions(doc.getPage(0));
            assertThat(images).hasSize(1);
            assertThat(images.get(0).x).isLessThan(doc.getPage(0).getCropBox().getWidth() / 2f);
        }
    }

    @Test
    @DisplayName("two client signers are placed side by side in the client field")
    void twoSignersOfOneParty() throws IOException {
        byte[] out = PdfSignatureStamper.stamp(render(SIGNATURE_BLOCK), List.of(
                new Stamp(Party.CLIENT, png(120, 60), LocalDate.of(2026, 11, 29)),
                new Stamp(Party.CLIENT, png(120, 60), LocalDate.of(2026, 11, 29))));
        try (PDDocument doc = PDDocument.load(out)) {
            List<Point2D.Float> images = imagePositions(doc.getPage(0));
            assertThat(images).hasSize(2);
            assertThat(images.get(0).x).isNotEqualTo(images.get(1).x);
            assertThat(images.get(0).y).isEqualTo(images.get(1).y);
        }
    }

    @Test
    @DisplayName("no label in the document: nothing is drawn; an undecodable image is skipped")
    void noLabelAndBadImage() throws IOException {
        byte[] noLabel = PdfSignatureStamper.stamp(render("<p>Bez podpisów</p>"),
                List.of(new Stamp(Party.CLIENT, png(50, 20), null)));
        try (PDDocument doc = PDDocument.load(noLabel)) {
            assertThat(imagePositions(doc.getPage(0))).isEmpty();
        }
        byte[] bad = PdfSignatureStamper.stamp(render(SIGNATURE_BLOCK),
                List.of(new Stamp(Party.CLIENT, new byte[] {1, 2, 3}, null),
                        new Stamp(Party.EXECUTOR, png(50, 20), null)));
        try (PDDocument doc = PDDocument.load(bad)) {
            assertThat(imagePositions(doc.getPage(0))).hasSize(1);
        }
    }

    /** Renders a body exactly as {@code PdfFreezeService} frames it (same page CSS, same body conversion). */
    static byte[] render(String body) {
        String xhtml = "<!DOCTYPE html><html><head><meta charset=\"utf-8\"/><style>"
                + "body{font-family:'Liberation Sans',sans-serif;font-size:12px;margin:40px;}"
                + "table{border-collapse:collapse;width:100%;margin:8px 0;}"
                + "td,th{border:1px solid #000;padding:4px;vertical-align:top;}p{margin:4px 0;}"
                + "</style></head><body><div class=\"doc-body\">"
                + PdfFreezeService.bodyToXhtml(body) + "</div></body></html>";
        return new OpenHtmlPdfRenderer().renderToPdf(xhtml);
    }

    private static byte[] png(int w, int h) throws IOException {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        var g = img.createGraphics();
        g.setColor(Color.BLUE);
        g.drawLine(0, h - 1, w - 1, 0);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    /** Lower-left corners of every image drawn on the page. */
    private static List<Point2D.Float> imagePositions(PDPage page) throws IOException {
        List<Point2D.Float> found = new ArrayList<>();
        PDFGraphicsStreamEngine engine = new PDFGraphicsStreamEngine(page) {
            @Override
            public void drawImage(PDImage pdImage) {
                Matrix m = getGraphicsState().getCurrentTransformationMatrix();
                found.add(new Point2D.Float(m.getTranslateX(), m.getTranslateY()));
            }

            @Override public void appendRectangle(Point2D p0, Point2D p1, Point2D p2, Point2D p3) { }
            @Override public void clip(int windingRule) { }
            @Override public void moveTo(float x, float y) { }
            @Override public void lineTo(float x, float y) { }
            @Override public void curveTo(float x1, float y1, float x2, float y2, float x3, float y3) { }
            @Override public Point2D getCurrentPoint() { return new Point2D.Float(); }
            @Override public void closePath() { }
            @Override public void endPath() { }
            @Override public void strokePath() { }
            @Override public void fillPath(int windingRule) { }
            @Override public void fillAndStrokePath(int windingRule) { }
            @Override public void shadingFill(COSName shadingName) { }
        };
        engine.processPage(page);
        return found;
    }
}
