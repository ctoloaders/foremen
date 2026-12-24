package com.foremen.service.ai;

/**
 * Stable codes of the AI features registered in {@link AiFeatureCatalog}. A new Gemini caller adds
 * a code here and a catalog row; it does not grow a private model property of its own.
 */
public final class AiFeatureCode {

    public static final String OCR = "OCR";
    public static final String ROOMS_IMPORT = "ROOMS_IMPORT";
    public static final String ROOMS_IMPORT_SINGLE = "ROOMS_IMPORT_SINGLE";
    public static final String ESTIMATE_PLAN = "ESTIMATE_PLAN";
    public static final String ESTIMATE_CHAT = "ESTIMATE_CHAT";
    public static final String MATERIAL_ANALOG = "MATERIAL_ANALOG";
    public static final String DASHBOARD_WIDGET = "DASHBOARD_WIDGET";
    public static final String TRANSLATION = "TRANSLATION";
    public static final String BANK_CLASSIFIER = "BANK_CLASSIFIER";
    public static final String GDRIVE_IMPORT_REPARSE = "GDRIVE_IMPORT_REPARSE";
    public static final String GDRIVE_IMPORT_SCRIPT_GEN = "GDRIVE_IMPORT_SCRIPT_GEN";
    public static final String GDRIVE_IMPORT_ROOM_TYPE = "GDRIVE_IMPORT_ROOM_TYPE";

    /** FOR-05-08 Round 11: compares an uploaded signed file with the previous version of the document. */
    public static final String DOCUMENT_SIGNING_CONTENT_CHECK = "DOCUMENT_SIGNING_CONTENT_CHECK";

    private AiFeatureCode() {
    }
}
