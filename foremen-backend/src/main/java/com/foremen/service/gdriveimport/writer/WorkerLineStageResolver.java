package com.foremen.service.gdriveimport.writer;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.foremen.service.gdriveimport.parse.ParseModel.OfertaLine;
import com.foremen.service.gdriveimport.parse.ParseModel.ScheduleCategory;
import com.foremen.service.gdriveimport.parse.ParseModel.WorkerLine;

/**
 * FOR-05-04c task 23.1 (Requirement 29, design A23 and I2) - the one place that decides which catalogue work and
 * which schedule stage a worker sheet line belongs to. {@code TEAM}, {@code SCHEDULE} and {@code WORK_REPORTS}
 * call it, so the three sections agree. The class is pure: the same line and context always give the same
 * placement (Requirement 29.9).
 *
 * <p>Work (29.2): the {@code Oferta} row with the same normalized Russian name (its code and Polish name go to
 * the {@link WorkMatcher}), then the catalogue by Russian name, then a unique approximate match
 * ({@link #FUZZY_MIN} and {@link #FUZZY_MARGIN}). Stage (29.3): the category number of the {@code Oferta} row,
 * then the catalogue category of the work; when both resolve to different stages the first wins and
 * {@code stageConflict} is set. A stage without both dates leaves the line unmatched ({@code noStageDates}).
 *
 * <p>Whether the project member covers the category (a condition of {@code HIGH} in Requirement 29.6) is not
 * known here: the callers lower the confidence themselves when it does not.
 */
final class WorkerLineStageResolver {

    static final double FUZZY_MIN = 0.85;
    static final double FUZZY_MARGIN = 0.10;

    static final String REASON_NOT_IN_ESTIMATE = ScheduleSectionWriter.REASON_NOT_IN_ESTIMATE;
    static final String REASON_NO_SCHEDULE = ScheduleSectionWriter.REASON_NO_SCHEDULE;
    static final String REASON_AMBIGUOUS_WORK = "ambiguousWork";
    static final String REASON_NO_STAGE_DATES = "noStageDates";

    /** The reasons the resolver itself can give; the writers add {@code noWorker}, {@code categoryNotCovered}, {@code assignRefused}. */
    static final Set<String> RESOLVER_REASONS =
            Set.of(REASON_NOT_IN_ESTIMATE, REASON_NO_SCHEDULE, REASON_AMBIGUOUS_WORK, REASON_NO_STAGE_DATES);

    /** Confidence of a placed line; an unmatched line has none. */
    enum Confidence {
        HIGH, MEDIUM
    }

    /**
     * What the resolver reads. {@code ofertaByRu} is keyed by {@link WorkMatcher#normalizeName}; {@code stagesByNo}
     * by the category number of the schedule sheet; {@code stagesByCatalogueCategory} by the catalogue category id
     * and {@code catalogueCategoryByWork} maps a catalogue work id to that id.
     */
    record Context(WorkMatcher matcher, Map<String, OfertaLine> ofertaByRu, Map<Integer, ScheduleCategory> stagesByNo,
                   Map<Long, ScheduleCategory> stagesByCatalogueCategory, Map<Long, Long> catalogueCategoryByWork,
                   NameIndex fuzzyIndex) {
        Context {
            ofertaByRu = ofertaByRu == null ? Map.of() : ofertaByRu;
            stagesByNo = stagesByNo == null ? Map.of() : stagesByNo;
            stagesByCatalogueCategory = stagesByCatalogueCategory == null ? Map.of() : stagesByCatalogueCategory;
            catalogueCategoryByWork = catalogueCategoryByWork == null ? Map.of() : catalogueCategoryByWork;
            fuzzyIndex = fuzzyIndex == null ? new NameIndex(java.util.List.of()) : fuzzyIndex;
        }
    }

    /**
     * The result for one line. A placed line has {@code workItemId}, {@code stage} (with both dates),
     * {@code confidence} and no {@code unmatchedReason}; an unmatched line has exactly one reason and no
     * confidence. {@code matchedName} and {@code similarity} are set for a fuzzy match only.
     */
    record Placement(Long workItemId, WorkMatcher.Method method, boolean fuzzy, Integer stageNo,
                     ScheduleCategory stage, boolean stageConflict, Confidence confidence, String unmatchedReason,
                     String matchedName, Double similarity) {

        boolean placed() {
            return unmatchedReason == null;
        }

        static Placement unmatched(String reason, Long workItemId, boolean fuzzy, Integer stageNo,
                                   ScheduleCategory stage, boolean conflict, String matchedName, Double similarity) {
            return new Placement(workItemId, null, fuzzy, stageNo, stage, conflict, null, reason, matchedName,
                    similarity);
        }
    }

    private record WorkHit(Long workItemId, WorkMatcher.Method method, boolean fuzzy, boolean fromOferta,
                           OfertaLine oferta, String matchedName, Double similarity) {
    }

    Placement place(WorkerLine line, Context ctx) {
        String name = line == null ? null : line.nameRu();
        String key = WorkMatcher.normalizeName(name);
        if (key.isEmpty()) {
            return Placement.unmatched(REASON_NOT_IN_ESTIMATE, null, false, null, null, false, null, null);
        }

        OfertaLine ofertaRow = ctx.ofertaByRu().get(key);
        WorkHit hit = exactWork(name, ofertaRow, ctx);
        if (hit == null) {
            NameIndex.Result r = ctx.fuzzyIndex().uniqueBest(name, FUZZY_MIN, FUZZY_MARGIN);
            if (r.best() == null) {
                return Placement.unmatched(REASON_NOT_IN_ESTIMATE, null, false, null, null, false, null, null);
            }
            if (r.ambiguous()) {
                return Placement.unmatched(REASON_AMBIGUOUS_WORK, null, true, null, null, false,
                        r.best().name(), r.similarity());
            }
            hit = new WorkHit(r.best().workItemId(), null, true, false, r.best().oferta(), r.best().name(),
                    r.similarity());
        }
        return placeOnStage(hit, ctx);
    }

    /** Steps (a) and (b) of Requirement 29.2; {@code null} when neither finds a work. */
    private static WorkHit exactWork(String name, OfertaLine ofertaRow, Context ctx) {
        if (ofertaRow != null) {
            Optional<WorkMatcher.Match> m = ctx.matcher().match(ofertaRow.lp(), ofertaRow.namePl(), name);
            if (m.isPresent()) {
                return new WorkHit(m.get().work().id(), m.get().method(), false, true, ofertaRow, null, null);
            }
        }
        Optional<WorkMatcher.Match> m = ctx.matcher().match(null, null, name);
        return m.map(x -> new WorkHit(x.work().id(), x.method(), false, false, ofertaRow, null, null)).orElse(null);
    }

    private static Placement placeOnStage(WorkHit hit, Context ctx) {
        Integer rowCategory = hit.oferta() == null ? null : hit.oferta().category();
        ScheduleCategory byRow = rowCategory == null ? null : ctx.stagesByNo().get(rowCategory);
        Long catalogueCategory = ctx.catalogueCategoryByWork().get(hit.workItemId());
        ScheduleCategory byCatalogue =
                catalogueCategory == null ? null : ctx.stagesByCatalogueCategory().get(catalogueCategory);

        ScheduleCategory stage = byRow != null ? byRow : byCatalogue;
        boolean conflict = byRow != null && byCatalogue != null && !sameStage(byRow, byCatalogue);

        if (stage == null) {
            return Placement.unmatched(REASON_NO_SCHEDULE, hit.workItemId(), hit.fuzzy(), null, null, false,
                    hit.matchedName(), hit.similarity());
        }
        if (stage.start() == null || stage.end() == null) {
            return Placement.unmatched(REASON_NO_STAGE_DATES, hit.workItemId(), hit.fuzzy(), stage.no(), stage,
                    conflict, hit.matchedName(), hit.similarity());
        }
        boolean high = hit.fromOferta() && byRow != null && !conflict;
        return new Placement(hit.workItemId(), hit.method(), hit.fuzzy(), stage.no(), stage, conflict,
                high ? Confidence.HIGH : Confidence.MEDIUM, null, hit.matchedName(), hit.similarity());
    }

    private static boolean sameStage(ScheduleCategory a, ScheduleCategory b) {
        return a == b || (a.no() != null && a.no().equals(b.no()));
    }
}
