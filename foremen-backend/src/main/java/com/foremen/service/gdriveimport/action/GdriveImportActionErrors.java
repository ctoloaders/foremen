package com.foremen.service.gdriveimport.action;

/** FOR-05-04c (design C2, C3) - coded refusals of {@link GdriveImportActionService#start}. */
public final class GdriveImportActionErrors {

    /** 400: the request names no section, a duplicate-only/unknown set, or {@code PROJECT} (Requirement 10.1). */
    public static final String INVALID_SECTIONS = "error.gdriveImportAction.invalidSections";
    /** 400: the action is missing or is not one of the four section actions (Requirement 10.2). */
    public static final String INVALID_ACTION = "error.gdriveImportAction.invalidAction";
    /** 404: the project does not exist. */
    public static final String PROJECT_NOT_FOUND = "error.gdriveImportAction.projectNotFound";
    /** 409: no {@code fileId} was given and the project has no stored source file (Requirement 11.2). */
    public static final String NO_SOURCE_FILE = "error.gdriveImportAction.noSourceFile";
    /** 409: {@code IMPORT_ONLY} on a section that already holds imported, unedited rows (Requirement 17.1). */
    public static final String ALREADY_IMPORTED = "error.gdriveImportAction.alreadyImported";
    /** 409: {@code IMPORT_AND_ADD} on {@code OFFER} (Requirement 17.5). */
    public static final String OFFER_ADD_NOT_ALLOWED = "error.gdriveImportAction.offerAddNotAllowed";

    private GdriveImportActionErrors() {
    }
}
