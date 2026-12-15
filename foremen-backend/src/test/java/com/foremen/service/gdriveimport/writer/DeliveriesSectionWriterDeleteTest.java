package com.foremen.service.gdriveimport.writer;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.foremen.service.gdriveimport.parse.ParseModel.DeliveryRow;
import com.foremen.service.gdriveimport.section.DeletePlan;
import com.foremen.service.gdriveimport.section.UnitOutcome;
import com.foremen.service.gdriveimport.writer.DeliveriesSectionWriter.DeleteUnit;
import com.foremen.service.gdriveimport.writer.DeliveriesSectionWriter.TaggedRow;

/**
 * FOR-05-04c task 10.10 - delete planning and the natural-key add path of the {@code DELIVERIES} writer.
 *
 * <p>Validates: Requirements 12.1, 13.2, 16.1, 17.2, 17.3
 */
class DeliveriesSectionWriterDeleteTest {

    private static final LocalDateTime FINISHED = LocalDateTime.of(2026, 1, 10, 12, 0);

    private static TaggedRow row(long id, boolean edited, Long requestId, Long materialId) {
        return new TaggedRow(id, 7L, edited ? FINISHED.plusMinutes(3) : FINISHED.minusMinutes(3), requestId,
                materialId);
    }

    @Test
    void uneditedRecordsAreDeletedPositionsFirstAndEditedOnesKept() {
        List<TaggedRow> positions = List.of(row(1, false, 10L, 20L), row(2, true, 11L, 21L));
        List<TaggedRow> requests = List.of(row(10, false, null, null), row(11, false, null, null),
                row(12, true, null, null));
        List<TaggedRow> materials = List.of(row(20, false, null, null), row(21, false, null, null));
        List<DeleteUnit> done = new ArrayList<>();
        DeletePlan plan = DeliveriesSectionWriter.planDelete(positions, requests, materials, id -> FINISHED, u -> {
            done.add(u);
            return UnitOutcome.SUCCEEDED;
        });

        // position 2 is edited: kept, and it holds request 11 and material 21, which are kept with it
        assertThat(plan.toDelete()).isEqualTo(3);
        for (int i = 0; i < plan.toDelete(); i++) {
            plan.deleteUnit().apply(i);
        }
        assertThat(done).containsExactly(
                new DeleteUnit(DeliveriesSectionWriter.ENTITY_POSITION, 1L),
                new DeleteUnit(DeliveriesSectionWriter.ENTITY_REQUEST, 10L),
                new DeleteUnit(DeliveriesSectionWriter.ENTITY_MATERIAL, 20L));
        assertThat(plan.kept()).isEqualTo(4);
        assertThat(plan.keptRecords()).allMatch(k -> DeletePlan.EDITED_AFTER_IMPORT.equals(k.code()));
        assertThat(plan.keptRecords().stream()
                .map(k -> k.params().get("entityType") + ":" + k.params().get("id")).toList())
                .containsExactlyInAnyOrder("PURCHASE_POSITION:2", "PURCHASE_REQUEST:11", "PURCHASE_REQUEST:12",
                        "PROJECT_MATERIAL:21");
    }

    @Test
    void withoutFinishedBaselineEverythingIsKept() {
        DeletePlan plan = DeliveriesSectionWriter.planDelete(List.of(row(1, false, null, null)),
                List.of(row(2, false, null, null)), List.of(row(3, false, null, null)), id -> null,
                u -> UnitOutcome.SUCCEEDED);
        assertThat(plan.toDelete()).isZero();
        assertThat(plan.kept()).isEqualTo(3);
    }

    @Test
    void naturalKeyMatchesWhatTheWriterStores() {
        String longName = "Płytka ".repeat(60);
        String stored = (longName.trim()).substring(0, DeliveriesSectionWriter.MAX_MODEL);
        String longRef = "Zamówienie specjalne dla klienta ".repeat(5);
        String storedRef = longRef.trim().substring(0, DeliveriesSectionWriter.MAX_REFERENCE);
        var index = NaturalKeyIndexes.Deliveries.of(List.of(
                new String[] {storedRef, stored},
                new String[] {null, "Fuga Mapei"}));

        assertThat(index.exists(delivery(longRef, longName.trim(), null))).isTrue();
        // a row without an order name matches a position without a request
        assertThat(index.exists(delivery(null, "Fuga", "Mapei"))).isTrue();
        assertThat(index.exists(delivery("5", "Fuga", "Mapei"))).isFalse();
    }

    private static DeliveryRow delivery(String order, String product, String model) {
        return new DeliveryRow(order, null, null, null, null, null, product, null, model, null, null, null, null,
                null, null, null, null, null, null, null, 1);
    }
}
