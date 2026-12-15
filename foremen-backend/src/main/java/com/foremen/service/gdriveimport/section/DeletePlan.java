package com.foremen.service.gdriveimport.section;

import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;

/**
 * FOR-05-04c (design C6) - what a section's delete step will do: {@code toDelete} units driven by
 * {@code deleteUnit(index)} the same way {@link SectionTask} drives {@code writeUnit}, and the records kept
 * because they were edited after the import ({@code kept}, listed in {@code keptRecords}).
 *
 * @param toDelete    number of delete units
 * @param kept        number of records kept (Requirement 13.2); equals {@code keptRecords.size()}
 * @param keptRecords one coded entry per kept record, for the report
 * @param deleteUnit  deletes the unit at the given index in its own transaction
 */
public record DeletePlan(int toDelete, int kept, List<KeptRecord> keptRecords,
                         IntFunction<UnitOutcome> deleteUnit) {

    public static final String EDITED_AFTER_IMPORT = "KEPT_EDITED_AFTER_IMPORT";

    public DeletePlan {
        keptRecords = keptRecords == null ? List.of() : List.copyOf(keptRecords);
        if (toDelete < 0 || kept < 0) {
            throw new IllegalArgumentException("toDelete and kept must not be negative");
        }
        if (deleteUnit == null) {
            deleteUnit = i -> UnitOutcome.SKIPPED;
        }
    }

    /** A record the delete step left in place: a report code plus its identifying parameters. */
    public record KeptRecord(String code, Map<String, ?> params) {

        public KeptRecord {
            params = params == null ? Map.of() : Map.copyOf(params);
        }

        /** A record kept because it was edited after its import job finished (Requirement 13.2). */
        public static KeptRecord editedAfterImport(String entityType, Long id) {
            return id == null
                    ? new KeptRecord(EDITED_AFTER_IMPORT, Map.of("entityType", entityType))
                    : new KeptRecord(EDITED_AFTER_IMPORT, Map.of("entityType", entityType, "id", id));
        }
    }

    /** A plan that deletes nothing. */
    public static DeletePlan empty() {
        return new DeletePlan(0, 0, List.of(), i -> UnitOutcome.SKIPPED);
    }

    /** A plan whose {@code kept} count is derived from the given kept records. */
    public static DeletePlan of(int toDelete, List<KeptRecord> keptRecords, IntFunction<UnitOutcome> deleteUnit) {
        List<KeptRecord> k = keptRecords == null ? List.of() : keptRecords;
        return new DeletePlan(toDelete, k.size(), k, deleteUnit);
    }
}
