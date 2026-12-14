package com.foremen.service.gdriveimport.writer;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel.OfertaData;
import com.foremen.service.gdriveimport.parse.ParseModel.OfertaLine;
import com.foremen.service.gdriveimport.parse.ParseModel.WorkersData;
import com.foremen.service.gdriveimport.section.SectionContext;

/**
 * FOR-05-04b tasks 4.7 and 4.8 - the matching of a worker sheet line to a catalog work, shared by the schedule
 * writer and the work reports writer so both place a line on the same work: the {@code Oferta} row with the
 * same Russian name first (its code and Polish name), then the catalog name.
 */
final class WorkerLineSupport {

    private WorkerLineSupport() {
    }

    /** Normalized Russian name of an {@code Oferta} row to {@code {lp, Polish name}}; empty when unreadable. */
    static Map<String, String[]> ofertaIndex(SectionContext context) {
        Map<String, String[]> index = new HashMap<>();
        for (OfertaLine l : ofertaLines(context)) {
            String key = WorkMatcher.normalizeName(l.nameRu());
            if (!key.isEmpty()) {
                index.putIfAbsent(key, new String[] {l.lp(), l.namePl()});
            }
        }
        return index;
    }

    /** The {@code Oferta} lines as a reference parse (optional: an unreadable group gives none). */
    static List<OfertaLine> ofertaLines(SectionContext context) {
        try {
            var result = context.parse(ParseGroup.OFERTA);
            if (result != null && result.ok() && result.data() != null) {
                return result.dataAs(OfertaData.class).lines();
            }
        } catch (RuntimeException ignored) {
            // the reference parse is optional: the catalog names are used then
        }
        return List.of();
    }

    /** The worker sheets as a reference parse (optional). */
    static WorkersData referenceWorkers(SectionContext context) {
        try {
            var result = context.parse(ParseGroup.WORKERS);
            if (result != null && result.ok() && result.data() != null) {
                return result.dataAs(WorkersData.class);
            }
        } catch (RuntimeException ignored) {
            // no worker lines
        }
        return new WorkersData(List.of(), List.of());
    }

    /** Matches a line by Russian name: through the {@code Oferta} row when there is one, else the catalog. */
    static Optional<WorkMatcher.Match> match(WorkMatcher matcher, Map<String, String[]> ofertaByRu, String nameRu) {
        String[] oferta = ofertaByRu.get(WorkMatcher.normalizeName(nameRu));
        return oferta != null ? matcher.match(oferta[0], oferta[1], nameRu) : matcher.match(null, null, nameRu);
    }
}
