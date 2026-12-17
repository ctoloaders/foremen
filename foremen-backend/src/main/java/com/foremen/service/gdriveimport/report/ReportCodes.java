package com.foremen.service.gdriveimport.report;

import java.util.List;
import java.util.Set;

/**
 * FOR-05-04b (Requirement 14.1; design B13) - the codes of the report lists. Each entry carries the
 * workbook sheet and row. The list matches {@code GDRIVE_IMPORT_REPORT_CODES} of the frontend
 * ({@code features/gdrive-import/types.ts}); a dotted code is a nested key under
 * {@code gdriveImport.report}.
 */
public final class ReportCodes {

    public static final String UNMAPPED_METRIC = "unmappedMetric";
    public static final String HEADER_FALLBACK = "headerFallback";
    public static final String ROOM_NAME_GENERATED = "roomNameGenerated";
    public static final String ROOM_NAME_DUPLICATE = "roomNameDuplicate";
    public static final String ROOM_TYPE_UNRESOLVED = "roomTypeUnresolved";
    public static final String UNMATCHED_WORKS = "unmatchedWorks";
    public static final String PRICE_DIFFERENCE = "priceDifference";
    public static final String QUANTITY_TO_FIRST_ROOM = "quantityToFirstRoom";
    public static final String ESTIMATE_TOTAL_MISMATCH = "reconciliation.estimateTotalMismatch";
    public static final String ANNEX_SKIPPED_NOT_ACTIVE = "annexSkippedNotActive";
    public static final String ANNEX_EMPTY = "annexEmpty";
    public static final String ANNEX_WITHOUT_DATE = "annexWithoutDate";
    public static final String WORKER_WITHOUT_SHEET = "workerWithoutSheet";
    public static final String WORKER_AMBIGUOUS = "workerAmbiguous";
    public static final String WORKER_GENERIC_NAME = "workerGenericName";
    public static final String WORKER_LINE_UNMATCHED = "workerLineUnmatched";
    public static final String SCHEDULE_WITHOUT_DATES = "scheduleWithoutDates";
    public static final String GANTT_DATE_MISMATCH = "ganttDateMismatch";
    public static final String PROGRESS_WITHOUT_WORKER = "progressWithoutWorker";
    public static final String PURCHASE_WITHOUT_DATE = "purchaseWithoutDate";
    public static final String PURCHASE_LINK_REJECTED = "purchaseLinkRejected";
    public static final String PURCHASE_FILE_COPY_FAILED = "purchaseFileCopyFailed";
    public static final String PAYMENT_ROW_SKIPPED = "paymentRowSkipped";
    public static final String PAYMENT_WITHOUT_DATE = "paymentWithoutDate";
    public static final String DELIVERY_STATUS_UNKNOWN = "deliveryStatusUnknown";
    public static final String DELIVERY_QUANTITY_UNPARSED = "deliveryQuantityUnparsed";
    /** FOR-05-04d 3.1 - a delivery row link too long for the material link and the note; WARNING. */
    public static final String DELIVERY_LINK_NOT_STORED = "deliveryLinkNotStored";
    /** FOR-05-04d 3.2 - the product page of a delivery row link could not be imported (producer, picture); WARNING. */
    public static final String DELIVERY_LINK_IMPORT_FAILED = "deliveryLinkImportFailed";
    /** FOR-05-04d 4.2 - the room of a planned material is not a room of the project; the row is skipped; WARNING. */
    public static final String PLANNED_MATERIAL_ROOM_UNRESOLVED = "plannedMaterialRoomUnresolved";
    /** FOR-05-04d 4.2 - the type of a planned material is no finishing material type; the row is skipped; WARNING. */
    public static final String PLANNED_MATERIAL_TYPE_UNRESOLVED = "plannedMaterialTypeUnresolved";
    /** FOR-05-04d 4.2 - no unique work for a planned material (several works: link left automatic; no estimate
     *  line: row skipped); WARNING. */
    public static final String PLANNED_MATERIAL_WORK_UNRESOLVED = "plannedMaterialWorkUnresolved";
    public static final String DEPENDENCY_FAILED = "dependencyFailed";
    public static final String SECTION_FAILED = "sectionFailed";
    /** FOR-05-04c (Requirement 17.4) - a natural-key match skipped without modification. */
    public static final String ALREADY_PRESENT = "alreadyPresent";

    /** FOR-05-04c (Requirement 31.1) - second increment. {@code roomTypeDetected}, {@code workReportsNotCreatedDraft}
     * and {@code workReportDeferredStage} are {@code INFO}; the others are {@code WARNING}. */
    public static final String ROOM_TYPE_DETECTED = "roomTypeDetected";
    public static final String VALIDATOR_MINOR_DEVIATION = "validatorMinorDeviation";
    public static final String ESTIMATE_TOTAL_DECIDED = "estimateTotalDecided";
    public static final String PROJECT_STATUS_AMBIGUOUS = "projectStatusAmbiguous";
    public static final String PROJECT_STATUS_UNDETECTED = "projectStatusUndetected";
    public static final String ANNEX_SKIPPED_DRAFT_PROJECT = "annexSkippedDraftProject";
    public static final String PAYMENT_SKIPPED_DRAFT_PROJECT = "paymentSkippedDraftProject";
    public static final String WORKER_LINE_FUZZY_MATCHED = "workerLineFuzzyMatched";
    public static final String WORKER_LINE_STAGE_CONFLICT = "workerLineStageConflict";
    public static final String WORKER_LINE_OVER_ASSIGNED = "workerLineOverAssigned";
    public static final String WORK_REPORTS_NOT_CREATED_DRAFT = "workReportsNotCreatedDraft";
    public static final String WORK_REPORT_DEFERRED_STAGE = "workReportDeferredStage";
    public static final String FLOOR_AREA_DECIDED = "floorAreaDecided";
    /** Every report list code, in the order of the frontend list. */
    public static final List<String> ALL = List.of(
            UNMAPPED_METRIC, HEADER_FALLBACK, ROOM_NAME_GENERATED, ROOM_NAME_DUPLICATE, ROOM_TYPE_UNRESOLVED,
            UNMATCHED_WORKS, PRICE_DIFFERENCE, QUANTITY_TO_FIRST_ROOM, ESTIMATE_TOTAL_MISMATCH,
            ANNEX_SKIPPED_NOT_ACTIVE, ANNEX_EMPTY, ANNEX_WITHOUT_DATE, WORKER_WITHOUT_SHEET, WORKER_AMBIGUOUS,
            WORKER_GENERIC_NAME, WORKER_LINE_UNMATCHED, SCHEDULE_WITHOUT_DATES, GANTT_DATE_MISMATCH,
            PROGRESS_WITHOUT_WORKER, PURCHASE_WITHOUT_DATE, PURCHASE_LINK_REJECTED, PURCHASE_FILE_COPY_FAILED,
            PAYMENT_ROW_SKIPPED, PAYMENT_WITHOUT_DATE, DELIVERY_STATUS_UNKNOWN, DELIVERY_QUANTITY_UNPARSED,
            DELIVERY_LINK_NOT_STORED, DELIVERY_LINK_IMPORT_FAILED, PLANNED_MATERIAL_ROOM_UNRESOLVED,
            PLANNED_MATERIAL_TYPE_UNRESOLVED, PLANNED_MATERIAL_WORK_UNRESOLVED, DEPENDENCY_FAILED, SECTION_FAILED, ALREADY_PRESENT,
            ROOM_TYPE_DETECTED, VALIDATOR_MINOR_DEVIATION, ESTIMATE_TOTAL_DECIDED, PROJECT_STATUS_AMBIGUOUS,
            PROJECT_STATUS_UNDETECTED, ANNEX_SKIPPED_DRAFT_PROJECT, PAYMENT_SKIPPED_DRAFT_PROJECT,
            WORKER_LINE_FUZZY_MATCHED, WORKER_LINE_STAGE_CONFLICT, WORKER_LINE_OVER_ASSIGNED,
            WORK_REPORTS_NOT_CREATED_DRAFT, WORK_REPORT_DEFERRED_STAGE, FLOOR_AREA_DECIDED);

    private static final Set<String> KNOWN = Set.copyOf(ALL);

    private ReportCodes() {
    }

    public static boolean isKnown(String code) {
        return code != null && KNOWN.contains(code);
    }
}
