package com.foremen.service.gdriveimport.section;

import java.util.List;
import java.util.Map;

import com.foremen.service.gdriveimport.GdriveImportSectionCode;

/**
 * FOR-05-04b (Requirements 21.1, 21.2; design B2) - the contract between {@link SectionTask} and the code
 * of one section. The task calls {@link #parse}, sets the total from {@link #total}, then calls
 * {@link #writeUnit} for index {@code 0 .. total-1}. {@code writeUnit} commits its own short transaction.
 * An exception from {@code writeUnit} fails that unit only; an exception from {@code parse} or
 * {@code total} fails the section ({@link SectionFailedException} carries the code).
 *
 * @param <P> the parsed plan of the section
 */
public interface SectionWriter<P> {

    GdriveImportSectionCode code();

    /** Parses (script, validators, AI re-parse). Runs in the {@code PARSING} stage. */
    P parse(SectionContext context);

    /** Number of units to write. */
    int total(P parsed);

    /** Writes one unit in its own transaction. */
    UnitOutcome writeUnit(SectionContext context, P parsed, int index);

    /**
     * FOR-05-04c (Requirement 12.2): tags a record this writer is about to create with the job and this
     * section's code. Call exactly once per created record, before the save, in the create's transaction.
     */
    default <T extends ImportTagged> T tag(T entity, SectionContext context) {
        return ImportTagger.tag(entity, context, code());
    }

    /**
     * FOR-05-04c (design C5/C6): plans the delete step of {@code DELETE_IMPORTED}/{@code IMPORT_AND_REPLACE}.
     * Default: nothing to delete; the writers of task 10 override it, partitioning
     * their tagged rows with {@link EditedAfterImportPartitioner} and listing kept rows in the plan.
     */
    default DeletePlan delete(SectionContext context) {
        return DeletePlan.empty();
    }

    /**
     * FOR-05-04c (Requirement 24.10; design A19): called by {@code SectionTask} before the delete step (not for
     * {@code DELETE_IMPORTED}). A writer whose group can need a user decision throws
     * {@code DecisionRequiredException} here, so a replace stops before it deletes anything. Default: nothing.
     */
    default void precheck(SectionContext context) {
    }

    /** Checkpoints of the section, evaluated after the last unit. */
    default List<Checkpoint> checkpoints(SectionContext context, P parsed) {
        return List.of();
    }

    /**
     * A checkpoint of the report. Placeholder shape that matches
     * {@code ImportReportBuilder.checkpoint}; task 4.12a may refine it.
     *
     * @param result {@code PASSED}, {@code WARNED}, {@code FAILED} or {@code SKIPPED}
     */
    record Checkpoint(String code, String result, int passed, int total, Map<String, ?> params) {
    }
}
