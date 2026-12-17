package com.foremen.service.gdriveimport.review;

import java.util.Map;
import java.util.Set;

import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.report.ReportCodes;

/**
 * FOR-05-04b (Requirement 22.5; design B13) - severity and suggested action code of every problem code.
 * The codes match {@code GDRIVE_IMPORT_PROBLEM_CODES} and {@code GDRIVE_IMPORT_ACTIONS} of the frontend.
 */
public final class ProblemCatalog {

    public static final String CHECKPOINT_FAILED = "checkpointFailed";
    public static final String CHECKPOINT_WARNED = "checkpointWarned";
    public static final String MONEY_CHECK_FAILED = "moneyCheckFailed";
    public static final String VALIDATOR_FAILED = "validatorFailed";
    public static final String MORE_PROBLEMS = "moreProblems";
    /** FOR-05-04c (Requirement 8.2): a script version was generated and activated during the job. */
    public static final String SCRIPT_VERSION_GENERATED = "scriptVersionGenerated";

    /** FOR-05-04c (Requirements 25.6, 25.10): a resolved decision, listed so a later reader sees it. */
    public static final String MONEY_DECISION_APPLIED = "moneyDecisionApplied";
    public static final String AREA_DECISION_APPLIED = "areaDecisionApplied";
    /** Decision codes of {@code gdrive_import_decisions.decision_code}. */
    public static final String DECISION_ESTIMATE_TOTAL = "ESTIMATE_TOTAL";
    public static final String DECISION_FLOOR_AREA = "FLOOR_AREA";
    private static final Set<String> INFOS = Set.of(
            SCRIPT_VERSION_GENERATED, ReportCodes.ROOM_TYPE_DETECTED, ReportCodes.WORK_REPORTS_NOT_CREATED_DRAFT,
            ReportCodes.WORK_REPORT_DEFERRED_STAGE, MONEY_DECISION_APPLIED, AREA_DECISION_APPLIED);
    private static final Set<String> ERRORS = Set.of(
            ReportCodes.UNMATCHED_WORKS, ReportCodes.ESTIMATE_TOTAL_MISMATCH, ReportCodes.SECTION_FAILED,
            ReportCodes.DEPENDENCY_FAILED, ReportCodes.PAYMENT_ROW_SKIPPED, ReportCodes.PURCHASE_FILE_COPY_FAILED,
            CHECKPOINT_FAILED, MONEY_CHECK_FAILED, VALIDATOR_FAILED);

    private static final Map<String, String> ACTIONS = Map.ofEntries(
            Map.entry(ReportCodes.UNMAPPED_METRIC, "reviewRoomData"),
            Map.entry(ReportCodes.HEADER_FALLBACK, "reviewWorkbookStructure"),
            Map.entry(ReportCodes.ROOM_NAME_GENERATED, "reviewRoomData"),
            Map.entry(ReportCodes.ROOM_NAME_DUPLICATE, "reviewRoomData"),
            Map.entry(ReportCodes.ROOM_TYPE_UNRESOLVED, "reviewRoomData"),
            Map.entry(ReportCodes.UNMATCHED_WORKS, "reviewUnmatchedWork"),
            Map.entry(ReportCodes.PRICE_DIFFERENCE, "reviewPriceDifference"),
            Map.entry(ReportCodes.QUANTITY_TO_FIRST_ROOM, "reviewRoomData"),
            Map.entry(ReportCodes.ESTIMATE_TOTAL_MISMATCH, "reviewTotals"),
            Map.entry(ReportCodes.ANNEX_SKIPPED_NOT_ACTIVE, "reviewAnnex"),
            Map.entry(ReportCodes.ANNEX_EMPTY, "reviewAnnex"),
            Map.entry(ReportCodes.ANNEX_WITHOUT_DATE, "enterMissingDates"),
            Map.entry(ReportCodes.WORKER_WITHOUT_SHEET, "addWorkerManually"),
            Map.entry(ReportCodes.WORKER_AMBIGUOUS, "resolveAmbiguousWorker"),
            Map.entry(ReportCodes.WORKER_GENERIC_NAME, "reviewWorkerLine"),
            Map.entry(ReportCodes.WORKER_LINE_UNMATCHED, "reviewWorkerLine"),
            Map.entry(ReportCodes.SCHEDULE_WITHOUT_DATES, "enterMissingDates"),
            Map.entry(ReportCodes.GANTT_DATE_MISMATCH, "reviewSchedule"),
            Map.entry(ReportCodes.PROGRESS_WITHOUT_WORKER, "reviewWorkerLine"),
            Map.entry(ReportCodes.PURCHASE_WITHOUT_DATE, "enterMissingDates"),
            Map.entry(ReportCodes.PURCHASE_LINK_REJECTED, "shareFileWithServiceAccount"),
            Map.entry(ReportCodes.PURCHASE_FILE_COPY_FAILED, "attachFileManually"),
            Map.entry(ReportCodes.PAYMENT_ROW_SKIPPED, "reviewPayments"),
            Map.entry(ReportCodes.PAYMENT_WITHOUT_DATE, "enterMissingDates"),
            Map.entry(ReportCodes.DELIVERY_STATUS_UNKNOWN, "reviewDeliveries"),
            Map.entry(ReportCodes.DELIVERY_QUANTITY_UNPARSED, "reviewDeliveries"),
            Map.entry(ReportCodes.DELIVERY_LINK_NOT_STORED, "reviewDeliveries"),
            Map.entry(ReportCodes.DELIVERY_LINK_IMPORT_FAILED, "reviewDeliveries"),
            Map.entry(ReportCodes.PLANNED_MATERIAL_ROOM_UNRESOLVED, "reviewDeliveries"),
            Map.entry(ReportCodes.PLANNED_MATERIAL_TYPE_UNRESOLVED, "reviewDeliveries"),
            Map.entry(ReportCodes.PLANNED_MATERIAL_WORK_UNRESOLVED, "reviewDeliveries"),
            Map.entry(ReportCodes.DEPENDENCY_FAILED, "retryImport"),
            Map.entry(ReportCodes.SECTION_FAILED, "retryImport"),
            Map.entry(VALIDATOR_FAILED, "reviewTotals"),
            Map.entry(MONEY_CHECK_FAILED, "reviewTotals"),
            Map.entry(SCRIPT_VERSION_GENERATED, "reviewWorkbookStructure"),
            Map.entry(ReportCodes.ROOM_TYPE_DETECTED, "reviewRoomData"),
            Map.entry(ReportCodes.VALIDATOR_MINOR_DEVIATION, "reviewTotals"),
            Map.entry(ReportCodes.ESTIMATE_TOTAL_DECIDED, "reviewTotals"),
            Map.entry(ReportCodes.FLOOR_AREA_DECIDED, "reviewRoomData"),
            Map.entry(ReportCodes.PROJECT_STATUS_AMBIGUOUS, "reviewWorkbookStructure"),
            Map.entry(ReportCodes.PROJECT_STATUS_UNDETECTED, "reviewWorkbookStructure"),
            Map.entry(ReportCodes.ANNEX_SKIPPED_DRAFT_PROJECT, "reviewAnnex"),
            Map.entry(ReportCodes.PAYMENT_SKIPPED_DRAFT_PROJECT, "reviewPayments"),
            Map.entry(ReportCodes.WORKER_LINE_FUZZY_MATCHED, "reviewWorkerLine"),
            Map.entry(ReportCodes.WORKER_LINE_STAGE_CONFLICT, "reviewWorkerLine"),
            Map.entry(ReportCodes.WORKER_LINE_OVER_ASSIGNED, "reviewWorkerLine"),
            Map.entry(ReportCodes.WORK_REPORTS_NOT_CREATED_DRAFT, "reviewWorkerLine"),
            Map.entry(ReportCodes.WORK_REPORT_DEFERRED_STAGE, "reviewWorkerLine"),
            Map.entry(MONEY_DECISION_APPLIED, "reviewTotals"),
            Map.entry(AREA_DECISION_APPLIED, "reviewTotals"),
            Map.entry(MORE_PROBLEMS, "showAllProblems"));

    private ProblemCatalog() {
    }

    public static Problem.Severity severity(String code) {
        if (INFOS.contains(code)) {
            return Problem.Severity.INFO;
        }
        return ERRORS.contains(code) ? Problem.Severity.ERROR : Problem.Severity.WARNING;
    }

    /** Suggested action code; a checkpoint problem takes the action of its section. */
    public static String action(String code, GdriveImportSectionCode section) {
        String a = ACTIONS.get(code);
        if (a != null) {
            return a;
        }
        return switch (section) {
            case PROJECT -> "reviewWorkbookStructure";
            case ROOMS -> "reviewRoomData";
            case ESTIMATE -> "reviewUnmatchedWork";
            case OFFER -> "reviewTotals";
            case ANNEXES -> "reviewAnnex";
            case TEAM -> "addWorkerManually";
            case SCHEDULE -> "reviewSchedule";
            case WORK_REPORTS -> "reviewWorkerLine";
            case MATERIALS -> "attachFileManually";
            case PAYMENTS -> "reviewPayments";
            case DELIVERIES -> "reviewDeliveries";
        };
    }
}
