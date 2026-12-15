package com.foremen.service.gdriveimport.writer;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import com.foremen.service.gdriveimport.parse.ParseModel.Room;
import com.foremen.service.gdriveimport.parse.ParseModel.RoomMetrics;
import com.foremen.service.gdriveimport.writer.NaturalKeyIndexes.WorkReportKey;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * FOR-05-04c task 9.4 - Property 5: natural-key matching never creates a duplicate and never loses an unmatched
 * item.
 *
 * <p>The batch is partitioned the way a section writer does it: an item is skipped when
 * {@link NaturalKeyIndex#exists} reports it, or when an item with the same key was already created in the
 * batch; otherwise it is created.
 *
 * <p><b>Validates: Requirements 17.2, 17.3</b>
 */
class NaturalKeyIndexesPropertyTest {

    private static final RoomMetrics NO_METRICS = new RoomMetrics(null, null, null, null, null, null, null, null,
            null, null, null, null, null, null);

    private record Partition<I>(List<I> skipped, List<I> created) {
    }

    private static <I, K> Partition<I> partition(NaturalKeyIndex<I> index, List<I> batch, Function<I, K> keyOf) {
        List<I> skipped = new ArrayList<>();
        List<I> created = new ArrayList<>();
        Set<K> createdKeys = new HashSet<>();
        for (I item : batch) {
            if (index.exists(item) || !createdKeys.add(keyOf.apply(item))) {
                skipped.add(item);
            } else {
                created.add(item);
            }
        }
        return new Partition<>(skipped, created);
    }

    /** The invariants of Property 5 for any index. */
    private static <I, K> void assertProperty(NaturalKeyIndex<I> index, List<I> batch, Function<I, K> keyOf,
                                              Set<K> existingKeys) {
        Partition<I> p = partition(index, batch, keyOf);

        // nothing is dropped or counted twice
        assertThat(p.skipped().size() + p.created().size()).isEqualTo(batch.size());
        List<I> union = new ArrayList<>(p.skipped());
        union.addAll(p.created());
        assertThat(union).containsExactlyInAnyOrderElementsOf(batch);

        // created items are absent from the existing set and pairwise distinct
        Set<K> seen = new HashSet<>();
        for (I item : p.created()) {
            assertThat(index.exists(item)).isFalse();
            assertThat(existingKeys).doesNotContain(keyOf.apply(item));
            assertThat(seen.add(keyOf.apply(item))).as("duplicate key created").isTrue();
        }

        // every skipped item is either already present or shares a key with a created item
        Set<K> createdKeys = new HashSet<>();
        p.created().forEach(i -> createdKeys.add(keyOf.apply(i)));
        for (I item : p.skipped()) {
            assertThat(index.exists(item) || createdKeys.contains(keyOf.apply(item))).isTrue();
        }

        // an unmatched key is never lost: it is represented by exactly one created item
        for (I item : batch) {
            K key = keyOf.apply(item);
            if (!index.exists(item)) {
                assertThat(createdKeys).contains(key);
            }
        }
    }

    // ------------------------------------------------------------------ ROOMS

    @Provide
    Arbitrary<List<String>> roomNames() {
        Arbitrary<String> base = Arbitraries.of("Salon", "salon", "SALON", "Łazienka 1", "lazienka 1", "Kuchnia",
                "kuchnia ", "Sypialnia", "Korytarz", "Hol");
        return base.list().ofMaxSize(8);
    }

    @Property
    void roomsNeverDuplicateAndNeverLoseAnItem(@ForAll("roomNames") List<String> existing,
                                               @ForAll("roomNames") List<String> parsed) {
        var index = new NaturalKeyIndexes.Rooms(existing);
        List<Room> batch = parsed.stream().map(n -> new Room(n, null, "B", 1, NO_METRICS)).toList();
        Set<String> existingKeys = new HashSet<>();
        existing.forEach(n -> existingKeys.add(WorkMatcher.normalizeName(n)));
        assertProperty(index, batch, r -> WorkMatcher.normalizeName(r.name()), existingKeys);
    }

    // ------------------------------------------------------------------ ESTIMATE (work item id)

    @Property
    void estimateNeverDuplicatesAndNeverLosesAnItem(
            @ForAll @net.jqwik.api.constraints.Size(max = 8) List<@net.jqwik.api.constraints.LongRange(min = 1, max = 10) Long> existing,
            @ForAll @net.jqwik.api.constraints.Size(max = 12) List<@net.jqwik.api.constraints.LongRange(min = 1, max = 10) Long> parsed) {
        var index = new NaturalKeyIndexes.Estimate(existing);
        assertProperty(index, parsed, id -> id, new HashSet<>(existing));
    }

    // ------------------------------------------------------------------ WORK_REPORTS

    @Provide
    Arbitrary<List<WorkReportKey>> reportKeys() {
        Arbitrary<Long> workers = Arbitraries.longs().between(1, 3);
        Arbitrary<Long> items = Arbitraries.longs().between(1, 3);
        Arbitrary<LocalDate> from = Arbitraries.integers().between(0, 2).map(d -> LocalDate.of(2026, 1, 5).plusDays(d));
        return net.jqwik.api.Combinators.combine(workers, items, from)
                .as((w, i, f) -> new WorkReportKey(w, i, f, f.plusDays(4))).list().ofMaxSize(10);
    }

    @Property
    void workReportsNeverDuplicateAndNeverLoseAnItem(
            @ForAll("reportKeys") List<WorkReportKey> existing, @ForAll("reportKeys") List<WorkReportKey> parsed) {
        var index = new NaturalKeyIndexes.WorkReports(existing);
        assertProperty(index, parsed, k -> k, new HashSet<>(existing));
    }
}
