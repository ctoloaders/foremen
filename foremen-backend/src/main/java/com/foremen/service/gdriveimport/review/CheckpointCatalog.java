package com.foremen.service.gdriveimport.review;

import static com.foremen.service.gdriveimport.GdriveImportSectionCode.ANNEXES;
import static com.foremen.service.gdriveimport.GdriveImportSectionCode.DELIVERIES;
import static com.foremen.service.gdriveimport.GdriveImportSectionCode.ESTIMATE;
import static com.foremen.service.gdriveimport.GdriveImportSectionCode.MATERIALS;
import static com.foremen.service.gdriveimport.GdriveImportSectionCode.OFFER;
import static com.foremen.service.gdriveimport.GdriveImportSectionCode.PAYMENTS;
import static com.foremen.service.gdriveimport.GdriveImportSectionCode.PROJECT;
import static com.foremen.service.gdriveimport.GdriveImportSectionCode.ROOMS;
import static com.foremen.service.gdriveimport.GdriveImportSectionCode.SCHEDULE;
import static com.foremen.service.gdriveimport.GdriveImportSectionCode.TEAM;
import static com.foremen.service.gdriveimport.GdriveImportSectionCode.WORK_REPORTS;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.validate.Tolerances;

/**
 * FOR-05-04b (Requirement 22.2; design B13) - the fixed checkpoint list of every section, in section
 * order, and the result rules. The codes match {@code GDRIVE_IMPORT_CHECKPOINTS} of the frontend
 * ({@code features/gdrive-import/types.ts}).
 *
 * <p>Result rules: {@code PASSED} when {@code passed == total}; {@code WARNED} for a warning-class
 * checkpoint, or when {@code passed / total >= 0.9} on a ratio checkpoint; {@code FAILED} otherwise.
 * A money check is {@code PASSED} within the money tolerance, {@code WARNED} within the minor band and {@code FAILED} above it. A
 * zero-expected checkpoint reports a count in {@code passed} and is {@code PASSED} at 0, {@code WARNED}
 * above it ({@code FAILED} for {@code noApprovedReports}). A skipped section gives {@code SKIPPED}.
 */
public final class CheckpointCatalog {

    /** How the result of a checkpoint is derived. */
    public enum Kind {
        /** {@code passed} of {@code total}: PASSED at all, WARNED from 90%, FAILED below. */
        RATIO,
        /** {@code passed} of {@code total}: PASSED at all, WARNED below (never FAILED). */
        WARNING_CLASS,
        /** {@code passed} is the reported count; 0 expected; any count WARNED. */
        ZERO_EXPECTED,
        /** {@code passed} is the reported count; 0 expected; any count FAILED. */
        ZERO_EXPECTED_FAILS,
        /** Compared figures {@code expected} / {@code actual} in the params, within the money tolerance. */
        MONEY
    }

    /**
     * @param moneyCheck the money check code of the review ({@code estimateTotal}, ...) for a
     *                   {@link Kind#MONEY} checkpoint, else {@code null}
     */
    public record Definition(String code, GdriveImportSectionCode section, Kind kind, String moneyCheck) {
    }

    /** Ratio threshold of a {@code WARNED} result. */
    public static final BigDecimal WARN_RATIO = new BigDecimal("0.9");

    public static final List<Definition> ALL = List.of(
            d("projectCardFilled", PROJECT, Kind.RATIO),
            d("projectStatusDetected", PROJECT, Kind.WARNING_CLASS),
            d("roomsCreated", ROOMS, Kind.RATIO),
            d("floorAreaMatches", ROOMS, Kind.RATIO),
            d("roomTypesResolved", ROOMS, Kind.RATIO),
            d("unmappedMetrics", ROOMS, Kind.ZERO_EXPECTED),
            d("linesCreated", ESTIMATE, Kind.RATIO),
            d("linesMatchedByCode", ESTIMATE, Kind.RATIO),
            money("totalMatchesSuma", ESTIMATE, "estimateTotal"),
            d("pricesMatchCatalog", ESTIMATE, Kind.RATIO),
            d("aiMetaWritten", ESTIMATE, Kind.WARNING_CLASS),
            d("offerCreated", OFFER, Kind.RATIO),
            d("offerApproved", OFFER, Kind.RATIO),
            d("projectActive", OFFER, Kind.RATIO),
            d("annexesCreated", ANNEXES, Kind.RATIO),
            d("annexSumsMatch", ANNEXES, Kind.RATIO),
            d("inactiveAnnexesWithAmounts", ANNEXES, Kind.ZERO_EXPECTED),
            money("estimatePlusAnnexesMatchesSuma", ANNEXES, "annexTotal"),
            d("workersResolved", TEAM, Kind.RATIO),
            d("ambiguousWorkers", TEAM, Kind.ZERO_EXPECTED),
            d("workersInTeam", TEAM, Kind.RATIO),
            d("barsCreated", SCHEDULE, Kind.RATIO),
            d("assignmentsCreated", SCHEDULE, Kind.RATIO),
            d("ganttDatesAgree", SCHEDULE, Kind.WARNING_CLASS),
            d("workerLinesMatchConfidence", SCHEDULE, Kind.WARNING_CLASS),
            d("reportsCreated", WORK_REPORTS, Kind.RATIO),
            d("linesMatchedToEstimate", WORK_REPORTS, Kind.RATIO),
            d("quantitiesVsProgress", WORK_REPORTS, Kind.RATIO),
            d("noApprovedReports", WORK_REPORTS, Kind.ZERO_EXPECTED_FAILS),
            d("purchasesCreated", MATERIALS, Kind.RATIO),
            d("filesCopied", MATERIALS, Kind.RATIO),
            d("linksRejected", MATERIALS, Kind.ZERO_EXPECTED),
            money("totalMatchesSheet", MATERIALS, "purchasesTotal"),
            d("datesPresent", MATERIALS, Kind.WARNING_CLASS),
            d("tranchesCreated", PAYMENTS, Kind.RATIO),
            d("paidMarked", PAYMENTS, Kind.RATIO),
            d("rowsUnderstood", PAYMENTS, Kind.RATIO),
            money("totalsMatchSummary", PAYMENTS, "paymentsTotal"),
            d("positionsCreated", DELIVERIES, Kind.RATIO),
            d("requestsCreated", DELIVERIES, Kind.RATIO),
            d("statusesRecognized", DELIVERIES, Kind.RATIO),
            d("quantitiesParsed", DELIVERIES, Kind.RATIO),
            d("plannedPositionsCreated", DELIVERIES, Kind.RATIO));

    private static final Map<String, Definition> BY_CODE = ALL.stream()
            .collect(Collectors.toMap(Definition::code, Function.identity(), (a, b) -> a, LinkedHashMap::new));

    private CheckpointCatalog() {
    }

    private static Definition d(String code, GdriveImportSectionCode section, Kind kind) {
        return new Definition(code, section, kind, null);
    }

    private static Definition money(String code, GdriveImportSectionCode section, String moneyCheck) {
        return new Definition(code, section, Kind.MONEY, moneyCheck);
    }

    public static Optional<Definition> find(String code) {
        return Optional.ofNullable(code == null ? null : BY_CODE.get(code));
    }

    public static List<Definition> forSection(GdriveImportSectionCode section) {
        return ALL.stream().filter(x -> x.section() == section).toList();
    }

    /** A checkpoint of a section that did not run: {@code SKIPPED}, 0 of 0. */
    public static Checkpoint skipped(Definition def) {
        return new Checkpoint(def.code(), def.section(), Checkpoint.Result.SKIPPED, 0, 0, Map.of());
    }

    /**
     * Applies the result rules to the figures a section reported.
     *
     * @param params the checkpoint params; a money checkpoint reads {@code expected} and {@code actual}
     */
    public static Checkpoint evaluate(Definition def, int passed, int total, Map<String, Object> params,
                                      Tolerances tolerances) {
        return evaluate(def, passed, total, params, tolerances, null);
    }

    /**
     * As above; {@code reported} is the result string the writer stored. {@code NOT_APPLICABLE} is taken as
     * reported (Requirement 28.6); any other value is recomputed by the rules.
     */
    public static Checkpoint evaluate(Definition def, int passed, int total, Map<String, Object> params,
                                      Tolerances tolerances, String reported) {
        if (Checkpoint.Result.NOT_APPLICABLE.name().equals(reported)) {
            return new Checkpoint(def.code(), def.section(), Checkpoint.Result.NOT_APPLICABLE, 0, 0,
                    params == null ? Map.of() : params);
        }
        int p = Math.max(0, passed);
        int t = Math.max(0, total);
        Map<String, Object> pr = params == null ? Map.of() : params;
        switch (def.kind()) {
            case MONEY -> {
                BigDecimal expected = number(pr.get("expected"));
                BigDecimal actual = number(pr.get("actual"));
                if (expected != null && actual != null) {
                    Checkpoint.Result r = switch (tolerances.band(actual.subtract(expected), Tolerances.Unit.MONEY)) {
                        case PASS -> Checkpoint.Result.PASSED;
                        case MINOR -> Checkpoint.Result.WARNED;
                        case MAJOR -> Checkpoint.Result.FAILED;
                    };
                    return new Checkpoint(def.code(), def.section(), r,
                            r == Checkpoint.Result.PASSED ? 1 : 0, 1, pr);
                }
                return new Checkpoint(def.code(), def.section(),
                        p == t ? Checkpoint.Result.PASSED : Checkpoint.Result.FAILED, p, t, pr);
            }
            case ZERO_EXPECTED -> {
                return new Checkpoint(def.code(), def.section(),
                        p == 0 ? Checkpoint.Result.PASSED : Checkpoint.Result.WARNED, p, t, pr);
            }
            case ZERO_EXPECTED_FAILS -> {
                return new Checkpoint(def.code(), def.section(),
                        p == 0 ? Checkpoint.Result.PASSED : Checkpoint.Result.FAILED, p, t, pr);
            }
            case WARNING_CLASS -> {
                return new Checkpoint(def.code(), def.section(),
                        p >= t ? Checkpoint.Result.PASSED : Checkpoint.Result.WARNED, p, t, pr);
            }
            default -> {
                Checkpoint.Result result;
                if (p >= t) {
                    result = Checkpoint.Result.PASSED;
                } else if (BigDecimal.valueOf(p).compareTo(WARN_RATIO.multiply(BigDecimal.valueOf(t))) >= 0) {
                    result = Checkpoint.Result.WARNED;
                } else {
                    result = Checkpoint.Result.FAILED;
                }
                return new Checkpoint(def.code(), def.section(), result, p, t, pr);
            }
        }
    }

    static BigDecimal number(Object o) {
        if (o instanceof BigDecimal b) {
            return b;
        }
        String s = o instanceof Number || o instanceof String ? o.toString().trim() : null;
        if (s == null || s.isEmpty()) {
            return null;
        }
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
