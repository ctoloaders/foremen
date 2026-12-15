package com.foremen.service.gdriveimport.writer;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.foremen.service.gdriveimport.parse.ParseModel.OfertaLine;
import com.foremen.service.gdriveimport.parse.ParseModel.ScheduleCategory;
import com.foremen.service.gdriveimport.parse.ParseModel.WorkerLine;
import com.foremen.service.gdriveimport.writer.WorkMatcher.CatalogWork;
import com.foremen.service.gdriveimport.writer.WorkerLineStageResolver.Confidence;
import com.foremen.service.gdriveimport.writer.WorkerLineStageResolver.Context;
import com.foremen.service.gdriveimport.writer.WorkerLineStageResolver.Placement;

/** FOR-05-04c task 23.1 - Requirement 29.2-29.4, 29.6, 29.7, 29.9. */
class WorkerLineStageResolverTest {

    private static final LocalDate D1 = LocalDate.of(2026, 3, 1);
    private static final LocalDate D2 = LocalDate.of(2026, 3, 10);

    private static final CatalogWork PLASTER = new CatalogWork(1L, "1.1", "Tynkowanie scian", "Штукатурка стен");
    private static final CatalogWork PAINT = new CatalogWork(2L, "2.1", "Malowanie scian", "Покраска стен");

    private final WorkerLineStageResolver resolver = new WorkerLineStageResolver();

    private static OfertaLine oferta(String lp, Integer category, String pl, String ru) {
        return new OfertaLine(lp, category, pl, ru, "m2", null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, 1);
    }

    private static ScheduleCategory stage(int no, LocalDate from, LocalDate to) {
        return new ScheduleCategory(no, "S" + no, null, null, null, null, null, null, from, to);
    }

    private static WorkerLine line(String ru) {
        return new WorkerLine(ru, "m2", BigDecimal.TEN, BigDecimal.ONE, BigDecimal.TEN, 1);
    }

    private static Context context(List<OfertaLine> oferta, Map<Integer, ScheduleCategory> byNo,
                                   Map<Long, ScheduleCategory> byCat, Map<Long, Long> catByWork) {
        List<CatalogWork> catalog = List.of(PLASTER, PAINT);
        WorkMatcher matcher = new WorkMatcher(catalog);
        Map<String, OfertaLine> byRu = new java.util.HashMap<>();
        List<NameIndex.Candidate> cands = new java.util.ArrayList<>();
        for (OfertaLine o : oferta) {
            byRu.putIfAbsent(WorkMatcher.normalizeName(o.nameRu()), o);
            matcher.match(o.lp(), o.namePl(), o.nameRu())
                    .ifPresent(m -> cands.add(new NameIndex.Candidate(o.nameRu(), m.work().id(), o)));
        }
        catalog.forEach(w -> cands.add(new NameIndex.Candidate(w.nameRu(), w.id(), null)));
        return new Context(matcher, byRu, byNo, byCat, catByWork, new NameIndex(cands));
    }

    @Test
    void oferta_row_and_stage_from_row_category_give_high() {
        Context ctx = context(List.of(oferta("1.1", 1, "Tynkowanie scian", "Штукатурка стен")),
                Map.of(1, stage(1, D1, D2)), Map.of(), Map.of());
        Placement p = resolver.place(line("Штукатурка стен"), ctx);
        assertThat(p.placed()).isTrue();
        assertThat(p.workItemId()).isEqualTo(1L);
        assertThat(p.stageNo()).isEqualTo(1);
        assertThat(p.confidence()).isEqualTo(Confidence.HIGH);
        assertThat(p.fuzzy()).isFalse();
    }

    @Test
    void catalogue_name_without_oferta_row_uses_catalogue_category_and_is_medium() {
        Context ctx = context(List.of(), Map.of(), Map.of(7L, stage(3, D1, D2)), Map.of(2L, 7L));
        Placement p = resolver.place(line("Покраска стен"), ctx);
        assertThat(p.placed()).isTrue();
        assertThat(p.workItemId()).isEqualTo(2L);
        assertThat(p.stageNo()).isEqualTo(3);
        assertThat(p.confidence()).isEqualTo(Confidence.MEDIUM);
    }

    @Test
    void differing_oferta_and_catalogue_stages_keep_the_oferta_stage_and_flag_conflict() {
        Context ctx = context(List.of(oferta("1.1", 1, "Tynkowanie scian", "Штукатурка стен")),
                Map.of(1, stage(1, D1, D2)), Map.of(9L, stage(2, D1, D2)), Map.of(1L, 9L));
        Placement p = resolver.place(line("Штукатурка стен"), ctx);
        assertThat(p.stageNo()).isEqualTo(1);
        assertThat(p.stageConflict()).isTrue();
        assertThat(p.confidence()).isEqualTo(Confidence.MEDIUM);
    }

    @Test
    void a_close_spelling_is_a_fuzzy_match_with_medium_confidence() {
        Context ctx = context(List.of(), Map.of(), Map.of(7L, stage(3, D1, D2)), Map.of(2L, 7L));
        Placement typo = resolver.place(line("Покраска стенн"), ctx);
        assertThat(typo.placed()).isTrue();
        assertThat(typo.fuzzy()).isTrue();
        assertThat(typo.workItemId()).isEqualTo(2L);
        assertThat(typo.similarity()).isGreaterThanOrEqualTo(0.85);
        assertThat(typo.confidence()).isEqualTo(Confidence.MEDIUM);
    }

    @Test
    void token_order_does_not_lower_the_similarity() {
        assertThat(NameIndex.similarity("стен покраска", "Покраска стен")).isEqualTo(1d);
    }

    @Test
    void two_close_candidates_are_ambiguous() {
        NameIndex index = new NameIndex(List.of(
                new NameIndex.Candidate("Покраска стен белая", 1L, null),
                new NameIndex.Candidate("Покраска стен белой", 2L, null)));
        NameIndex.Result r = index.uniqueBest("Покраска стен белаяя", 0.85, 0.10);
        assertThat(r.ambiguous()).isTrue();
    }

    @Test
    void an_unknown_name_is_not_in_estimate() {
        Context ctx = context(List.of(), Map.of(), Map.of(), Map.of());
        Placement p = resolver.place(line("Совсем другая работа"), ctx);
        assertThat(p.placed()).isFalse();
        assertThat(p.unmatchedReason()).isEqualTo("notInEstimate");
        assertThat(p.confidence()).isNull();
    }

    @Test
    void a_stage_without_dates_is_unmatched_no_stage_dates() {
        Context ctx = context(List.of(oferta("1.1", 1, "Tynkowanie scian", "Штукатурка стен")),
                Map.of(1, stage(1, D1, null)), Map.of(), Map.of());
        Placement p = resolver.place(line("Штукатурка стен"), ctx);
        assertThat(p.unmatchedReason()).isEqualTo("noStageDates");
    }

    @Test
    void a_work_without_any_stage_is_unmatched_no_schedule() {
        Context ctx = context(List.of(), Map.of(), Map.of(), Map.of());
        Placement p = resolver.place(line("Покраска стен"), ctx);
        assertThat(p.unmatchedReason()).isEqualTo("noSchedule");
    }

    @Test
    void the_same_input_gives_the_same_placement() {
        Context ctx = context(List.of(oferta("1.1", 1, "Tynkowanie scian", "Штукатурка стен")),
                Map.of(1, stage(1, D1, D2)), Map.of(), Map.of());
        assertThat(resolver.place(line("Штукатурка стен"), ctx)).isEqualTo(resolver.place(line("Штукатурка стен"), ctx));
    }
}
