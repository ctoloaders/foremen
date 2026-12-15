package com.foremen.service.gdriveimport.writer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.foremen.dao.model.WorkCategoryEntity;
import com.foremen.dao.model.WorkItemEntity;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel.HarmonogramPracData;
import com.foremen.service.gdriveimport.parse.ParseModel.OfertaLine;
import com.foremen.service.gdriveimport.parse.ParseModel.ScheduleCategory;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.writer.WorkMatcher.CatalogWork;

/**
 * FOR-05-04c task 23.3 (Requirement 29.1, design A23 and I2) - builds the {@link WorkerLineStageResolver.Context}
 * that {@code TEAM}, {@code SCHEDULE} and {@code WORK_REPORTS} share, from the same inputs: the catalogue works,
 * the {@code Oferta} rows and the {@code Harmonogram prac} categories. Because the three sections build it the
 * same way, a worker line gets the same work, category and stage in each of them.
 */
final class WorkerLineStages {

    private WorkerLineStages() {
    }

    /**
     * Reads the reference parses and builds the context. The works must be loaded inside a transaction (their
     * category is lazy); the result holds no entities.
     */
    static WorkerLineStageResolver.Context load(SectionContext context, Iterable<WorkItemEntity> works) {
        return build(works, WorkerLineSupport.ofertaLines(context), referenceStages(context));
    }

    /** The {@code Harmonogram prac} categories as a reference parse (optional: an unreadable group gives none). */
    static List<ScheduleCategory> referenceStages(SectionContext context) {
        try {
            var result = context.parse(ParseGroup.HARMONOGRAM_PRAC);
            if (result != null && result.ok() && result.data() != null) {
                return result.dataAs(HarmonogramPracData.class).categories();
            }
        } catch (RuntimeException ignored) {
            // no stages: every line is then unmatched with noSchedule
        }
        return List.of();
    }

    /** Pure assembly of the context. Inactive works are ignored. */
    static WorkerLineStageResolver.Context build(Iterable<WorkItemEntity> works, List<OfertaLine> oferta,
                                                 List<ScheduleCategory> stages) {
        List<CatalogWork> catalogue = new ArrayList<>();
        Map<Long, Long> categoryByWork = new HashMap<>();
        Map<Long, WorkCategoryEntity> categories = new LinkedHashMap<>();
        for (WorkItemEntity w : works) {
            if (!w.isActive()) {
                continue;
            }
            catalogue.add(new CatalogWork(w.getId(), w.getCode(), w.getNamePL(), w.getNameRU()));
            WorkCategoryEntity category = w.getWorkCategory();
            if (category != null && category.getId() != null) {
                categoryByWork.put(w.getId(), category.getId());
                categories.putIfAbsent(category.getId(), category);
            }
        }
        WorkMatcher matcher = new WorkMatcher(catalogue);

        Map<String, OfertaLine> ofertaByRu = new HashMap<>();
        List<NameIndex.Candidate> candidates = new ArrayList<>();
        for (OfertaLine l : oferta) {
            String key = WorkMatcher.normalizeName(l.nameRu());
            if (key.isEmpty()) {
                continue;
            }
            ofertaByRu.putIfAbsent(key, l);
            matcher.match(l.lp(), l.namePl(), l.nameRu())
                    .ifPresent(m -> candidates.add(new NameIndex.Candidate(l.nameRu(), m.work().id(), l)));
        }
        for (CatalogWork w : catalogue) {
            if (w.nameRu() != null && !w.nameRu().isBlank()) {
                candidates.add(new NameIndex.Candidate(w.nameRu(), w.id(), null));
            }
        }

        Map<Integer, ScheduleCategory> stagesByNo = new HashMap<>();
        Map<Long, ScheduleCategory> stagesByCategory = new HashMap<>();
        for (ScheduleCategory stage : stages) {
            if (stage.no() != null) {
                stagesByNo.putIfAbsent(stage.no(), stage);
            }
            Long categoryId = ScheduleSectionWriter.categoryId(List.copyOf(categories.values()), stage);
            if (categoryId != null) {
                stagesByCategory.putIfAbsent(categoryId, stage);
            }
        }
        return new WorkerLineStageResolver.Context(matcher, ofertaByRu, stagesByNo, stagesByCategory,
                categoryByWork, new NameIndex(candidates));
    }
}
