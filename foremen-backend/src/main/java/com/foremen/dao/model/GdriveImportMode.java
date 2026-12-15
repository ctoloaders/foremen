package com.foremen.dao.model;

/**
 * FOR-05-04c (Requirement 10.2; design A8) - the mode of a Google Drive import job. A {@code null}
 * stored mode (rows from before FOR-05-04c) is read as {@link #INITIAL_IMPORT}.
 */
public enum GdriveImportMode {
    INITIAL_IMPORT,
    IMPORT_ONLY,
    IMPORT_AND_ADD,
    IMPORT_AND_REPLACE,
    DELETE_IMPORTED;

    /** Parses a stored value; {@code null} or blank yields {@link #INITIAL_IMPORT}. */
    public static GdriveImportMode fromStored(String value) {
        if (value == null || value.isBlank()) {
            return INITIAL_IMPORT;
        }
        return valueOf(value.trim());
    }

    /** True for modes that run the section's delete step before parsing. */
    public boolean deletesFirst() {
        return this == IMPORT_AND_REPLACE || this == DELETE_IMPORTED;
    }
}
