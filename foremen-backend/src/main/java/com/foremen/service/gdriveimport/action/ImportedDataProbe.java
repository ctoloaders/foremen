package com.foremen.service.gdriveimport.action;

import com.foremen.service.gdriveimport.GdriveImportSectionCode;

/**
 * FOR-05-04c (design A11) - answers whether a project still holds rows tagged with a section code (by any
 * of the project's jobs) that were not edited after their own job finished (design A10).
 */
public interface ImportedDataProbe {

    boolean hasUneditedImportedRows(Long projectId, GdriveImportSectionCode section);
}
