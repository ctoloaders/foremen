package com.foremen.service.gdriveimport.writer;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.foremen.service.gdriveimport.parse.ParseModel.DeliveryRow;

/**
 * FOR-05-04d task 3.1 - the product link and the row comment of a {@code Harmonogram dostaw} row are kept.
 *
 * <p>Validates: FOR-05-04b Requirement 13 (deliveries section)
 */
class DeliveriesSectionWriterLinkTest {

    private static DeliveryRow row(String link, String comment) {
        return new DeliveryRow("Zamówienie 1", null, null, null, null, null, "Płytka", null, "Model X", "2", null,
                null, null, null, null, null, null, link, comment, null, 5);
    }

    @Test
    void shortLinkIsKeptAsIsOnTheMaterialAndNotRepeatedInTheNote() {
        DeliveryRow r = row("https://shop.pl/p/1?a=b", null);
        assertThat(DeliveriesSectionWriter.materialLink(r)).isEqualTo("https://shop.pl/p/1?a=b");
        assertThat(DeliveriesSectionWriter.linkStored(r)).isTrue();
        assertThat(DeliveriesSectionWriter.notes(r)).isNull();
    }

    @Test
    void longLinkIsKeptWholeInTheNoteFirstEvenWithLongComment() {
        String link = "https://shop.pl/p?q=" + "x".repeat(1100);
        DeliveryRow r = row(link, "k".repeat(3000));
        assertThat(DeliveriesSectionWriter.materialLink(r)).isNull();
        assertThat(DeliveriesSectionWriter.linkStored(r)).isTrue();
        String notes = DeliveriesSectionWriter.notes(r);
        assertThat(notes).startsWith("Link: " + link + "; ");
        assertThat(notes.length()).isEqualTo(2000);
    }

    @Test
    void linkTooLongForTheNoteIsReportedNotStored() {
        DeliveryRow r = row("https://shop.pl/" + "y".repeat(2100), null);
        assertThat(DeliveriesSectionWriter.materialLink(r)).isNull();
        assertThat(DeliveriesSectionWriter.linkStored(r)).isFalse();
        assertThat(DeliveriesSectionWriter.notes(r)).isNull();
    }

    @Test
    void commentIsCopiedToTheNote() {
        DeliveryRow r = row("https://shop.pl/p/1", "zamówić do piątku");
        assertThat(DeliveriesSectionWriter.notes(r)).isEqualTo("zamówić do piątku");
    }

    @Test
    void rowWithoutLinkAndCommentIsUnchanged() {
        DeliveryRow r = row(null, " ");
        assertThat(DeliveriesSectionWriter.materialLink(r)).isNull();
        assertThat(DeliveriesSectionWriter.linkStored(r)).isTrue();
        assertThat(DeliveriesSectionWriter.notes(r)).isNull();
    }

    @Test
    void sameRowGivesTheSameLinkAndNoteOnRerun() {
        DeliveryRow r = row("https://shop.pl/p?q=" + "x".repeat(1100), "komentarz");
        assertThat(DeliveriesSectionWriter.notes(r)).isEqualTo(DeliveriesSectionWriter.notes(r));
        assertThat(DeliveriesSectionWriter.materialLink(r)).isEqualTo(DeliveriesSectionWriter.materialLink(r));
    }
}
