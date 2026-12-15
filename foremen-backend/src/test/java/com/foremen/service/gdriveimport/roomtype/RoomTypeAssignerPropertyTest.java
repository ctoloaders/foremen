package com.foremen.service.gdriveimport.roomtype;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.foremen.service.gdriveimport.roomtype.RoomTypeAssigner.Assigned;
import com.foremen.service.gdriveimport.roomtype.RoomTypeAssigner.Method;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * FOR-05-04c task 19.4 - Property 8: room-type assignment always lands in the catalogue and never overrides an
 * exact match.
 *
 * <p>The "detector receives only open names" half of the property belongs to the writer pre-pass (task 19.5/19.6);
 * the pure assigner is checked here for the other halves, including that a detector answer for an exactly
 * resolved name is ignored.
 *
 * <p><b>Validates: Requirements 21.1, 21.4, 21.5, 21.6, 21.11</b>
 */
class RoomTypeAssignerPropertyTest {

    private static final List<String[]> POOL = List.of(
            new String[] {"pokoj", "Комната", "Pokój"},
            new String[] {"sypialnia", "Спальня", "Sypialnia"},
            new String[] {"lazienka", "Ванная", "Łazienka"},
            new String[] {"kuchnia", "Кухня", "Kuchnia"},
            new String[] {"salon", "Гостиная", "Salon"},
            new String[] {"korytarz", "Коридор", "Korytarz"},
            new String[] {"garderoba", "Гардероб", "Garderoba"},
            new String[] {"balkon", "Балкон", "Balkon"});

    private static final List<String> FOREIGN_CODES = List.of("garage", "loft", "", "  ", "POKOJ", "Kuchnia");

    private record Scenario(List<CatalogueEntry> catalogue, List<String> names, Map<String, Detected> answer,
            double threshold) {}

    @Provide
    Arbitrary<List<CatalogueEntry>> catalogues() {
        return Arbitraries.integers().between(1, POOL.size()).flatMap(n ->
                Arbitraries.shuffle(POOL).map(shuffled -> {
                    List<CatalogueEntry> out = new ArrayList<>();
                    for (int i = 0; i < n; i++) {
                        String[] p = shuffled.get(i);
                        out.add(new CatalogueEntry((long) (i + 1) * 10, p[0], p[1], p[2]));
                    }
                    return out;
                }));
    }

    private static Arbitrary<String> nameFor(List<CatalogueEntry> cat) {
        Arbitrary<String> exact = Arbitraries.of(cat).flatMap(e ->
                Arbitraries.of(e.code(), e.nameRu(), e.namePl(), e.namePl() + " 2", e.nameRu() + " 3"));
        Arbitrary<String> free = Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(12);
        Arbitrary<String> mixed = Arbitraries.of("Sypialnia główna", "Łazienka przy wejściu", "Alkowa", "Xyzzy");
        return Arbitraries.oneOf(exact, free, mixed);
    }

    private static Arbitrary<Detected> detectedFor(List<CatalogueEntry> cat) {
        Arbitrary<String> code = Arbitraries.oneOf(
                Arbitraries.of(cat).map(CatalogueEntry::code),
                Arbitraries.of(FOREIGN_CODES),
                Arbitraries.just((String) null));
        Arbitrary<Double> conf = Arbitraries.oneOf(
                Arbitraries.doubles().between(-0.5, 1.5),
                Arbitraries.of(0.0, 1.0, Double.NaN));
        return Combinators.combine(code, conf).as(Detected::new);
    }

    @Provide
    Arbitrary<Scenario> scenarios() {
        return catalogues().flatMap(cat -> {
            Arbitrary<List<String>> names = nameFor(cat).list().ofMaxSize(15);
            return names.flatMap(ns -> Combinators.combine(
                    answers(cat, ns),
                    Arbitraries.doubles().between(0.0, 1.0))
                    .as((a, t) -> new Scenario(cat, ns, a, t)));
        });
    }

    private static Arbitrary<Map<String, Detected>> answers(List<CatalogueEntry> cat, List<String> names) {
        if (names.isEmpty()) {
            return Arbitraries.just(Map.of());
        }
        // an answer (or none) for every name
        return detectedFor(cat).optional().list().ofSize(names.size()).map(list -> {
                    Map<String, Detected> m = new HashMap<>();
                    for (int i = 0; i < names.size(); i++) {
                        Detected d = list.get(i).orElse(null);
                        if (d != null) {
                            m.put(names.get(i), d);
                        }
                    }
                    return m;
                });
    }

    private static Set<Long> ids(List<CatalogueEntry> cat) {
        return cat.stream().map(CatalogueEntry::id).collect(Collectors.toSet());
    }

    private static CatalogueEntry entry(List<CatalogueEntry> cat, Long id) {
        return cat.stream().filter(e -> e.id().equals(id)).findFirst().orElseThrow();
    }

    @Property(tries = 300)
    void everyNameGetsACatalogueType(@ForAll("scenarios") Scenario s) {
        Map<String, Assigned> out = RoomTypeAssigner.assign(s.names(), s.catalogue(), s.answer(), s.threshold());

        assertThat(out.keySet()).containsExactlyInAnyOrderElementsOf(Set.copyOf(s.names()));
        for (Assigned a : out.values()) {
            assertThat(ids(s.catalogue())).contains(a.roomTypeId());
            assertThat(a.code()).isEqualTo(entry(s.catalogue(), a.roomTypeId()).code());
        }
    }

    @Property(tries = 300)
    void exactMatchIsNeverOverriddenByTheDetector(@ForAll("scenarios") Scenario s) {
        Map<String, Assigned> withAnswer =
                RoomTypeAssigner.assign(s.names(), s.catalogue(), s.answer(), s.threshold());
        Map<String, Assigned> withoutAnswer = RoomTypeAssigner.assign(s.names(), s.catalogue(), Map.of(), s.threshold());

        for (String name : s.names()) {
            if (withoutAnswer.get(name).method() == Method.EXACT) {
                assertThat(withAnswer.get(name)).isEqualTo(withoutAnswer.get(name));
            }
        }
    }

    @Property(tries = 300)
    void detectorAnswerIsUsedOnlyWhenValid(@ForAll("scenarios") Scenario s) {
        Map<String, Assigned> out = RoomTypeAssigner.assign(s.names(), s.catalogue(), s.answer(), s.threshold());
        Set<String> codes = s.catalogue().stream().map(e -> e.code().toLowerCase()).collect(Collectors.toSet());

        for (String name : s.names()) {
            Assigned a = out.get(name);
            Detected d = s.answer().get(name);
            boolean valid = d != null && d.code() != null && !Double.isNaN(d.confidence())
                    && d.confidence() >= s.threshold() && codes.contains(d.code().toLowerCase());
            if (a.method() == Method.AI) {
                assertThat(valid).isTrue();
                assertThat(a.code()).isEqualToIgnoringCase(d.code());
                assertThat(a.confidence()).isEqualTo(d.confidence());
            } else if (a.method() != Method.EXACT) {
                assertThat(valid).as("valid answer for non-exact name %s must be used", name).isFalse();
            }
        }
    }

    @Property(tries = 100)
    void emptyOrNullAnswerStillAssignsEveryName(@ForAll("scenarios") Scenario s) {
        for (Map<String, Detected> none : java.util.Arrays.asList(Map.<String, Detected>of(), null)) {
            Map<String, Assigned> out = RoomTypeAssigner.assign(s.names(), s.catalogue(), none, s.threshold());
            assertThat(out).hasSameSizeAs(Set.copyOf(s.names()));
            assertThat(out.values()).allSatisfy(a -> {
                assertThat(a.method()).isNotEqualTo(Method.AI);
                assertThat(ids(s.catalogue())).contains(a.roomTypeId());
            });
        }
    }
}
