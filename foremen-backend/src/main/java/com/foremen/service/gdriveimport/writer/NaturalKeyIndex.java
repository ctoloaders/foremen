package com.foremen.service.gdriveimport.writer;

/**
 * FOR-05-04c task 9.3 (design A12, Requirement 17.3) - answers "does the project already hold this item?" for
 * one section, by the section's natural key. An implementation is loaded once per section task from the
 * project's existing rows (see {@link NaturalKeyIndexes}) and never modifies anything.
 *
 * @param <I> the item as the section writer sees it (a parsed row, or the key resolved by the writer)
 */
@FunctionalInterface
public interface NaturalKeyIndex<I> {

    /** @return {@code true} when a record with the natural key of {@code item} already exists */
    boolean exists(I item);
}
