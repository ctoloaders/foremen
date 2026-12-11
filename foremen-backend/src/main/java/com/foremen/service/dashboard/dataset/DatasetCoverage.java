package com.foremen.service.dashboard.dataset;

import java.util.Map;
import java.util.Set;

/**
 * Resources that intentionally have no dashboard dataset (FOR-10 Requirement 6.2a / 6.2e), each with a
 * one-line justification. {@code DatasetCoverageTest} fails when a seeded resource code is neither
 * required by a registered {@link Dataset} nor listed here.
 */
public final class DatasetCoverage {

    private static final String REFERENCE = "reference data (dictionary): joined only as label fields";
    private static final String PERMISSION_CATALOG = "technical permission catalog, no business data";

    /** Resource code to justification. */
    public static final Map<String, String> EXCLUDED = Map.ofEntries(
            Map.entry("MEASUREMENT_UNITS", REFERENCE),
            Map.entry("CURRENCIES", REFERENCE),
            Map.entry("VAT_RATES", REFERENCE),
            Map.entry("ROOM_TYPES", REFERENCE),
            Map.entry("WORKER_TYPES", REFERENCE),
            Map.entry("WORK_CATEGORIES", REFERENCE),
            Map.entry("DELIVERY_CATEGORIES", REFERENCE),
            Map.entry("DELIVERY_STATUSES", REFERENCE),
            Map.entry("UNPLANNED_EXPENSE_CATEGORIES", REFERENCE),
            Map.entry("MATERIAL_CATEGORIES", REFERENCE),
            Map.entry("MATERIAL_TYPES", REFERENCE),
            Map.entry("MATERIALS", REFERENCE),
            Map.entry("MATERIAL_PRODUCERS", REFERENCE),
            Map.entry("MATERIAL_SELLERS", REFERENCE),
            Map.entry("CONSTRUCTION_MATERIAL_TYPES", REFERENCE),
            Map.entry("OFFER_PACKAGES", REFERENCE),
            Map.entry("PACKAGE_ASSORTMENT", REFERENCE),
            Map.entry("PROJECT_MATERIALS", "project-scoped extension of the finishing-materials catalog, no own business data (FOR-11-00 R14.8)"),
            Map.entry("POSITION_APPROVALS", "workflow history and action-only permission; positions are already covered by the FOR-11-00 datasets (FOR-11-02 R21.3)"),
            Map.entry("PAYMENTS", "retired by FOR-11-06: grants moved to CLIENT_PAYMENTS, which guards the PAYMENTS dataset"),
            Map.entry("CLIENT_PROFORMAS", "retired by FOR-11-06: grants moved to CLIENT_PAYMENTS, whose datasets (PAYMENT_TRANCHES, CLIENT_PROFORMAS) cover the data"),
            Map.entry("RESOURCES", PERMISSION_CATALOG),
            Map.entry("OPERATIONS", PERMISSION_CATALOG),
            Map.entry("EXPENSE_UPLOAD", "action-only permission (upload), no own data"),
            Map.entry("WORK_RELATED_WORKS", "link table of the work catalog (work to related work), no own business data (FOR-04-11)"),
            Map.entry("STANDARD_WORK_SETS", "configuration: which catalog works belong to the standard set of a room type, no own business data (FOR-04-11)"),
            Map.entry("DASHBOARD_WIDGETS", "widget definitions are dashboard configuration, not business data"),
            Map.entry("WORK_EXECUTORS", "reference directory of contract executors (legal data, bank accounts), no dashboard value (FOR-05-14 R1.8)"),
            Map.entry("CLIENT_PROFILES", "personal data of clients (NIP, address, phone, e-mail), never exposed to dashboards or the AI assistant (FOR-05-14 R2.8)"),
            Map.entry("AI_SETTINGS", "AI model and instruction configuration, not business data"),
            Map.entry("NOTIFICATION_CHANNELS", "per-user channel preferences and linked chat/phone addresses, personal data never exposed to dashboards (FOR-05-07c R15.5)"),
            Map.entry("NOTIFICATION_DELIVERY_LOG", "technical delivery log with rendered message bodies, never exposed to dashboards or the AI assistant (FOR-05-07c R15.5)"),
            Map.entry("MESSAGE_TEMPLATES", "notification text configuration, not business data (FOR-05-07c R15.5)"),
            Map.entry("NOTIFICATION_CHANNELS_ADMIN", "per-user delivery settings, not business data (FOR-05-07c R21)"));

    public static Set<String> excludedCodes() {
        return EXCLUDED.keySet();
    }

    private DatasetCoverage() {
    }
}
