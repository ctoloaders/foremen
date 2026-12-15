package com.foremen.service.gdriveimport.section;

/**
 * FOR-05-04c (Requirement 12.1; design A9) - an entity that carries the import provenance pair
 * ({@code import_job_id}, {@code import_section_code}). Both stay {@code null} for records not created
 * by an import.
 */
public interface ImportTagged {

    Long getImportJobId();

    void setImportJobId(Long importJobId);

    String getImportSectionCode();

    void setImportSectionCode(String importSectionCode);
}
