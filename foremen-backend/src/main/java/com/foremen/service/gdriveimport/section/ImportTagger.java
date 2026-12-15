package com.foremen.service.gdriveimport.section;

import com.foremen.service.gdriveimport.GdriveImportSectionCode;

/**
 * FOR-05-04c (Requirements 12.1, 12.2; design A9) - the shared provenance tagging helper. A writer calls
 * {@link #tag} exactly once per record it creates, before the record is saved, so the tag is persisted by
 * the same insert in the same transaction. The tag is write-once: an entity that already carries a tag is
 * left untouched, and the columns are mapped {@code updatable = false}.
 */
public final class ImportTagger {

    private ImportTagger() {
    }

    /** Tags {@code entity} with the job of {@code context} and the given section; returns the entity. */
    public static <T extends ImportTagged> T tag(T entity, SectionContext context, GdriveImportSectionCode section) {
        return tag(entity, context.jobId(), section);
    }

    public static <T extends ImportTagged> T tag(T entity, Long jobId, GdriveImportSectionCode section) {
        if (entity == null || jobId == null || section == null) {
            throw new IllegalArgumentException("entity, jobId and section are required to tag an import record");
        }
        if (entity.getImportJobId() != null || entity.getImportSectionCode() != null) {
            return entity;
        }
        entity.setImportJobId(jobId);
        entity.setImportSectionCode(section.name());
        return entity;
    }
}
