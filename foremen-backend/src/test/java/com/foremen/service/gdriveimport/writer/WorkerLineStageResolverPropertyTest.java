package com.foremen.service.gdriveimport.writer;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import com.foremen.service.gdriveimport.parse.ParseModel.OfertaLine;
import com.foremen.service.gdriveimport.parse.ParseModel.ScheduleCategory;
import com.foremen.service.gdriveimport.parse.ParseModel.WorkerLine;
import com.foremen.service.gdriveimport.writer.WorkMatcher.CatalogWork;
import com.foremen.service.gdriveimport.writer.WorkerLineStageResolver.Confidence;
import com.foremen.service.gdriveimport.writer.WorkerLineStageResolver.Context;
import com.foremen.service.gdriveimport.writer.WorkerLineStageResolver.Placement;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * FOR-05-04c task 23.2 - Property 14: every worker line is placed once or reported unmatched with a reason.
 *
 * <p>Validates: Requirements 29.2, 29.3, 29.4, 29.6, 29.7, 29.9
 */
class WorkerLineStageResolverPropertyTest {

    private static final List<CatalogWork> CATALOG = List.of(
            new CatalogWork(1L, "1.1", "Tynkowanie scian", "Штукатурка стен"),
            new CatalogWork(2L, "2.1", "Malowanie sufitu", "Покраска потолка"),
            new CatalogWork(3L, "3.1", "Ukladanie plytek", "Укладка плитки"),
            new CatalogWork(4L, "4.1", "Montaz drzwi", "Монтаж дверей"));

    private final WorkerLineStageResolver resolver = new WorkerLineStageResolver();

    private record Scenario(Context ctx, List<WorkerLine> lines, Map<String, OfertaLine> ofertaByRu) {
    }

    private static WorkerLine line(String ru) {
        return new WorkerLine(ru, "m2", BigDecimal.TEN, BigDecimal.ONE, BigDecimal.TEN, 1);
    }

    private static OfertaLine oferta(CatalogWork w, Integer category) {
        return new OfertaLine(w.code(), category, w.namePl(), w.nameRu(), "m2", null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, 1);
    }

    private static ScheduleCategory stage(int no, LocalDate from, LocalDate to) {
        return new ScheduleCategory(no, "S" + no, null, null, null, null, null, null, from, to);
    }

    private static LocalDate maybeDate(Random rnd) {
        return rnd.nextInt(4) == 0 ? null : LocalDate.of(2026, 3, 1).plusDays(rnd.nextInt(60));
    }

    private static Scenario scenario(long seed) {
        Random rnd = new Random(seed);

        Map<Integer, ScheduleCategory> pool = new HashMap<>();
        for (int no = 1; no <= 6; no++) {
            pool.put(no, stage(no, maybeDate(rnd), maybeDate(rnd)));
        }
        Map<Integer, ScheduleCategory> byNo = new HashMap<>();
        pool.forEach((no, s) -> {
            if (rnd.nextInt(5) != 0) {
                byNo.put(no, s);
            }
        });
        Map<Long, ScheduleCategory> byCat = new HashMap<>();
        for (long cat = 1; cat <= 3; cat++) {
            if (rnd.nextBoolean()) {
                byCat.put(cat, pool.get(1 + rnd.nextInt(6)));
            }
        }
        Map<Long, Long> catByWork = new HashMap<>();
        for (CatalogWork w : CATALOG) {
            if (rnd.nextBoolean()) {
                catByWork.put(w.id(), 1L + rnd.nextInt(3));
            }
        }

        WorkMatcher matcher = new WorkMatcher(CATALOG);
        Map<String, OfertaLine> byRu = new HashMap<>();
        List<NameIndex.Candidate> candidates = new ArrayList<>();
        for (CatalogWork w : CATALOG) {
            if (rnd.nextBoolean()) {
                Integer category = rnd.nextInt(4) == 0 ? null : 1 + rnd.nextInt(6);
                OfertaLine row = oferta(w, category);
                byRu.put(WorkMatcher.normalizeName(row.nameRu()), row);
                candidates.add(new NameIndex.Candidate(row.nameRu(), w.id(), row));
            }
        }
        CATALOG.forEach(w -> candidates.add(new NameIndex.Candidate(w.nameRu(), w.id(), null)));
        Context ctx = new Context(matcher, byRu, byNo, byCat, catByWork, new NameIndex(candidates));

        List<WorkerLine> lines = new ArrayList<>();
        int count = rnd.nextInt(8);
        for (int i = 0; i < count; i++) {
            String name = CATALOG.get(rnd.nextInt(CATALOG.size())).nameRu();
            switch (rnd.nextInt(4)) {
                case 0 -> name = name + "н";
                case 1 -> name = "Другая работа " + rnd.nextInt(1000);
                case 2 -> name = name.toUpperCase();
                default -> {
                }
            }
            lines.add(line(name));
        }
        return new Scenario(ctx, lines, byRu);
    }

    @Provide
    Arbitrary<Long> seeds() {
        return Arbitraries.longs();
    }

    @Property
    void everyLineIsPlacedOnceOrUnmatchedWithOneReason(@ForAll("seeds") long seed) {
        Scenario s = scenario(seed);

        List<Placement> results = s.lines().stream().map(l -> resolver.place(l, s.ctx())).toList();

        assertThat(results).hasSameSizeAs(s.lines());
        long placed = results.stream().filter(Placement::placed).count();
        long unmatched = results.stream().filter(p -> !p.placed()).count();
        assertThat(placed + unmatched).isEqualTo(s.lines().size());

        for (Placement p : results) {
            if (p.placed()) {
                assertThat(p.workItemId()).isNotNull();
                assertThat(CATALOG.stream().map(CatalogWork::id)).contains(p.workItemId());
                assertThat(p.stage()).isNotNull();
                assertThat(p.stageNo()).isEqualTo(p.stage().no());
                assertThat(p.stage().start()).isNotNull();
                assertThat(p.stage().end()).isNotNull();
                assertThat(p.confidence()).isIn(Confidence.HIGH, Confidence.MEDIUM);
                assertThat(p.unmatchedReason()).isNull();
            } else {
                assertThat(p.unmatchedReason()).isIn(WorkerLineStageResolver.RESOLVER_REASONS);
                assertThat(p.confidence()).isNull();
            }
        }
    }

    @Property
    void aHighPlacementTakesItsWorkAndStageFromTheOfertaRow(@ForAll("seeds") long seed) {
        Scenario s = scenario(seed);

        for (WorkerLine l : s.lines()) {
            Placement p = resolver.place(l, s.ctx());
            if (p.confidence() == Confidence.HIGH) {
                OfertaLine row = s.ofertaByRu().get(WorkMatcher.normalizeName(l.nameRu()));
                assertThat(row).isNotNull();
                assertThat(p.fuzzy()).isFalse();
                assertThat(row.category()).isNotNull();
                assertThat(p.stageNo()).isEqualTo(row.category());
                assertThat(p.stageConflict()).isFalse();
            }
            if (p.fuzzy() || p.stageConflict()) {
                assertThat(p.confidence()).isNotEqualTo(Confidence.HIGH);
            }
        }
    }

    @Property
    void theSameInputAlwaysGivesTheSamePlacement(@ForAll("seeds") long seed) {
        Scenario s = scenario(seed);

        for (WorkerLine l : s.lines()) {
            assertThat(resolver.place(l, s.ctx())).isEqualTo(resolver.place(l, s.ctx()));
        }
    }

    @Provide
    Arbitrary<String> words() {
        return Arbitraries.strings().withCharRange('а', 'я').ofMinLength(8).ofMaxLength(12);
    }

    @Property
    void twoCandidatesWithinTheMarginAreAmbiguous(@ForAll("words") String word) {
        NameIndex index = new NameIndex(List.of(
                new NameIndex.Candidate(word + "а", 1L, null),
                new NameIndex.Candidate(word + "б", 2L, null)));
        Context ctx = new Context(new WorkMatcher(CATALOG), Map.of(), Map.of(1, stage(1, LocalDate.of(2026, 3, 1),
                LocalDate.of(2026, 3, 5))), Map.of(), Map.of(), index);

        Placement p = resolver.place(line(word + "в"), ctx);

        assertThat(p.placed()).isFalse();
        assertThat(p.unmatchedReason()).isEqualTo(WorkerLineStageResolver.REASON_AMBIGUOUS_WORK);
    }
}
