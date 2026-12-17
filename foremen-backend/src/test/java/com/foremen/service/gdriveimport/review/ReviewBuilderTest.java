package com.foremen.service.gdriveimport.review;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.foremen.dao.model.GdriveImportSectionStatus;
import com.foremen.dao.model.GdriveImportStatus;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.report.ReportCodes;
import com.foremen.service.gdriveimport.validate.Tolerances;

/**
 * FOR-05-04b task 4.12a - checkpoint rules, score, problems and the five verdicts on fixtures.
 *
 * <p><b>Validates: Requirements 22.1, 22.2, 22.3, 22.4, 22.5, 22.6, 22.7</b>
 */
class ReviewBuilderTest {

    private final ReviewBuilder builder = new ReviewBuilder(Tolerances.defaults());

    // ------------------------------------------------------------------------------------------ fixtures

    private static Map<String, Object> cp(String code, int passed, int total) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("passed", passed);
        m.put("total", total);
        return m;
    }

    private static Map<String, Object> money(String code, String expected, String actual) {
        Map<String, Object> m = cp(code, 1, 1);
        m.put("params", Map.of("expected", new BigDecimal(expected), "actual", new BigDecimal(actual)));
        return m;
    }

    /** Every checkpoint of the section passes. */
    private static List<Map<String, Object>> passing(GdriveImportSectionCode code) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (CheckpointCatalog.Definition d : CheckpointCatalog.forSection(code)) {
            out.add(switch (d.kind()) {
                case MONEY -> money(d.code(), "1000.00", "1000.00");
                case ZERO_EXPECTED, ZERO_EXPECTED_FAILS -> cp(d.code(), 0, 0);
                default -> cp(d.code(), 5, 5);
            });
        }
        return out;
    }

    private static ReviewInput.SectionResult section(GdriveImportSectionCode code, GdriveImportSectionStatus status,
                                                     List<Map<String, Object>> checkpoints,
                                                     Map<String, Object> lists) {
        Map<String, Object> part = new LinkedHashMap<>();
        part.put("checkpoints", checkpoints);
        part.put("lists", lists);
        return new ReviewInput.SectionResult(code, status, 5, 5, 0, 0, 0, null, part);
    }

    private static List<ReviewInput.SectionResult> allCompleted() {
        List<ReviewInput.SectionResult> out = new ArrayList<>();
        for (GdriveImportSectionCode c : GdriveImportSectionCode.ordered()) {
            out.add(section(c, GdriveImportSectionStatus.COMPLETED, passing(c), Map.of()));
        }
        return out;
    }

    private static List<ReviewInput.SectionResult> replace(List<ReviewInput.SectionResult> sections,
                                                           ReviewInput.SectionResult replacement) {
        List<ReviewInput.SectionResult> out = new ArrayList<>(sections);
        out.replaceAll(s -> s.code() == replacement.code() ? replacement : s);
        return out;
    }

    private Review build(GdriveImportStatus status, List<ReviewInput.SectionResult> sections) {
        return builder.build(new ReviewInput(status, sections, "PLN"));
    }

    private static Checkpoint find(Review review, String code) {
        return review.checkpoints().stream().filter(c -> c.code().equals(code)).findFirst().orElseThrow();
    }

    // -------------------------------------------------------------------------------- checkpoint rules

    @Test
    void catalogCodesAreTheFrontendCheckpointCodesInSectionOrder() {
        assertThat(CheckpointCatalog.ALL).extracting(CheckpointCatalog.Definition::code).containsExactly(
                "projectCardFilled", "projectStatusDetected", "roomsCreated", "floorAreaMatches", "roomTypesResolved",
                "unmappedMetrics", "linesCreated",
                "linesMatchedByCode", "totalMatchesSuma", "pricesMatchCatalog", "aiMetaWritten", "offerCreated",
                "offerApproved", "projectActive", "annexesCreated", "annexSumsMatch", "inactiveAnnexesWithAmounts",
                "estimatePlusAnnexesMatchesSuma", "workersResolved", "ambiguousWorkers", "workersInTeam",
                "barsCreated", "assignmentsCreated", "ganttDatesAgree", "workerLinesMatchConfidence", "reportsCreated",
                "linesMatchedToEstimate", "quantitiesVsProgress", "noApprovedReports", "purchasesCreated",
                "filesCopied", "linksRejected", "totalMatchesSheet", "datesPresent", "tranchesCreated",
                "paidMarked", "rowsUnderstood", "totalsMatchSummary", "positionsCreated", "requestsCreated",
                "statusesRecognized", "quantitiesParsed", "plannedPositionsCreated");
    }

    @Test
    void ratioCheckpointIsPassedWarnedOrFailed() {
        CheckpointCatalog.Definition d = CheckpointCatalog.find("linesCreated").orElseThrow();
        Tolerances t = Tolerances.defaults();
        assertThat(CheckpointCatalog.evaluate(d, 94, 94, null, t).result()).isEqualTo(Checkpoint.Result.PASSED);
        assertThat(CheckpointCatalog.evaluate(d, 91, 94, null, t).result()).isEqualTo(Checkpoint.Result.WARNED);
        assertThat(CheckpointCatalog.evaluate(d, 90, 100, null, t).result()).isEqualTo(Checkpoint.Result.WARNED);
        assertThat(CheckpointCatalog.evaluate(d, 89, 100, null, t).result()).isEqualTo(Checkpoint.Result.FAILED);
    }

    @Test
    void warningClassCheckpointIsNeverFailed() {
        CheckpointCatalog.Definition d = CheckpointCatalog.find("datesPresent").orElseThrow();
        assertThat(CheckpointCatalog.evaluate(d, 1, 10, null, Tolerances.defaults()).result())
                .isEqualTo(Checkpoint.Result.WARNED);
    }

    @Test
    void zeroExpectedCheckpointsReportACount() {
        Tolerances t = Tolerances.defaults();
        CheckpointCatalog.Definition links = CheckpointCatalog.find("linksRejected").orElseThrow();
        CheckpointCatalog.Definition approved = CheckpointCatalog.find("noApprovedReports").orElseThrow();
        assertThat(CheckpointCatalog.evaluate(links, 0, 4, null, t).result()).isEqualTo(Checkpoint.Result.PASSED);
        assertThat(CheckpointCatalog.evaluate(links, 2, 4, null, t).result()).isEqualTo(Checkpoint.Result.WARNED);
        assertThat(CheckpointCatalog.evaluate(approved, 1, 4, null, t).result())
                .isEqualTo(Checkpoint.Result.FAILED);
    }

    @Test
    void moneyCheckIsPassedWithinToleranceAndFailedOutside() {
        CheckpointCatalog.Definition d = CheckpointCatalog.find("totalMatchesSuma").orElseThrow();
        Tolerances t = Tolerances.defaults();
        Map<String, Object> within = Map.of("expected", new BigDecimal("1000.00"), "actual", new BigDecimal("1001.00"));
        Map<String, Object> outside = Map.of("expected", new BigDecimal("1000.00"), "actual", new BigDecimal("1001.01"));
        assertThat(CheckpointCatalog.evaluate(d, 0, 0, within, t).result()).isEqualTo(Checkpoint.Result.PASSED);
        assertThat(CheckpointCatalog.evaluate(d, 1, 1, outside, t).result()).isEqualTo(Checkpoint.Result.FAILED);
    }

    // ------------------------------------------------------------ FOR-05-04c: bands, NOT_APPLICABLE, decisions

    @Test
    void moneyCheckUsesTheMinorBand() {
        CheckpointCatalog.Definition d = CheckpointCatalog.find("totalMatchesSuma").orElseThrow();
        Tolerances t = new Tolerances(new BigDecimal("1.00"), new BigDecimal("0.01"), new BigDecimal("10.00"),
                new BigDecimal("0.10"));
        BigDecimal base = new BigDecimal("1000.00");
        assertThat(CheckpointCatalog.evaluate(d, 0, 0, Map.of("expected", base, "actual", new BigDecimal("1001.00")), t)
                .result()).isEqualTo(Checkpoint.Result.PASSED);
        assertThat(CheckpointCatalog.evaluate(d, 0, 0, Map.of("expected", base, "actual", new BigDecimal("1010.00")), t)
                .result()).isEqualTo(Checkpoint.Result.WARNED);
        assertThat(CheckpointCatalog.evaluate(d, 0, 0, Map.of("expected", base, "actual", new BigDecimal("1010.01")), t)
                .result()).isEqualTo(Checkpoint.Result.FAILED);
    }

    @Test
    void notApplicableCheckpointIsKeptOutOfScoreAndVerdict() {
        List<Map<String, Object>> offer = passing(GdriveImportSectionCode.OFFER);
        offer.replaceAll(c -> {
            Map<String, Object> m = new LinkedHashMap<>(c);
            m.put("result", "NOT_APPLICABLE");
            m.put("passed", 0);
            m.put("total", 0);
            return m;
        });
        Review review = build(GdriveImportStatus.COMPLETED, replace(allCompleted(),
                section(GdriveImportSectionCode.OFFER, GdriveImportSectionStatus.COMPLETED, offer, Map.of())));
        int na = CheckpointCatalog.forSection(GdriveImportSectionCode.OFFER).size();
        assertThat(review.verdict()).isEqualTo(Review.SUCCESS);
        assertThat(review.checkpoints().stream().filter(c -> c.result() == Checkpoint.Result.NOT_APPLICABLE).count())
                .isEqualTo(na);
        assertThat(review.score().checkpointsTotal()).isEqualTo(CheckpointCatalog.ALL.size() - na);
        assertThat(review.score().checkpointsPassed()).isEqualTo(CheckpointCatalog.ALL.size() - na);
    }

    @Test
    void resolvedDecisionsAreInformationalProblemsAndDoNotChangeTheVerdict() {
        ReviewInput input = new ReviewInput(GdriveImportStatus.COMPLETED, allCompleted(), "PLN", List.of(
                new ReviewInput.ResolvedDecision("ESTIMATE_TOTAL", "SUMA", new BigDecimal("1000.00"), "SUMA"),
                new ReviewInput.ResolvedDecision("FLOOR_AREA", "WYMIARY", new BigDecimal("50.5"), "DECLARED")));
        Review review = builder.build(input);
        assertThat(review.verdict()).isEqualTo(Review.SUCCESS);
        assertThat(review.problems()).extracting(Problem::code).containsExactlyInAnyOrder(
                ProblemCatalog.MONEY_DECISION_APPLIED, ProblemCatalog.AREA_DECISION_APPLIED);
        assertThat(review.problems()).allMatch(p -> p.severity() == Problem.Severity.INFO);
        assertThat(ProblemCatalog.action(ProblemCatalog.MONEY_DECISION_APPLIED, GdriveImportSectionCode.ESTIMATE))
                .isEqualTo("reviewTotals");
    }

    @Test
    void secondIncrementProblemSeverities() {
        for (String code : List.of(ReportCodes.ROOM_TYPE_DETECTED, ReportCodes.WORK_REPORTS_NOT_CREATED_DRAFT,
                ReportCodes.WORK_REPORT_DEFERRED_STAGE)) {
            assertThat(ProblemCatalog.severity(code)).isEqualTo(Problem.Severity.INFO);
        }
        for (String code : List.of(ReportCodes.VALIDATOR_MINOR_DEVIATION, ReportCodes.ESTIMATE_TOTAL_DECIDED,
                ReportCodes.FLOOR_AREA_DECIDED, ReportCodes.WORKER_LINE_OVER_ASSIGNED)) {
            assertThat(ProblemCatalog.severity(code)).isEqualTo(Problem.Severity.WARNING);
        }
    }

    // ------------------------------------------------------------------------------------------- verdicts

    @Test
    void verdictSuccess() {
        Review review = build(GdriveImportStatus.COMPLETED, allCompleted());

        assertThat(review.verdict()).isEqualTo(Review.SUCCESS);
        assertThat(review.problems()).isEmpty();
        assertThat(review.checkpoints()).hasSize(CheckpointCatalog.ALL.size());
        assertThat(review.score().checkpointsPassed()).isEqualTo(CheckpointCatalog.ALL.size());
        assertThat(review.score().itemsTotal()).isEqualTo(11 * 5);
        assertThat(review.score().itemsSucceeded()).isEqualTo(11 * 5);
        assertThat(review.moneyChecks()).extracting(Review.MoneyCheck::code)
                .containsExactly("estimateTotal", "annexTotal", "purchasesTotal", "paymentsTotal");
    }

    @Test
    void verdictSuccessWithWarnings() {
        List<Map<String, Object>> materials = passing(GdriveImportSectionCode.MATERIALS);
        materials.replaceAll(c -> "datesPresent".equals(c.get("code")) ? cp("datesPresent", 9, 10) : c);
        Map<String, Object> lists = Map.of(ReportCodes.PURCHASE_WITHOUT_DATE,
                List.of(Map.of("sheet", "Mat. budowlane", "row", 7)));
        List<ReviewInput.SectionResult> sections = replace(allCompleted(),
                section(GdriveImportSectionCode.MATERIALS, GdriveImportSectionStatus.COMPLETED_WITH_WARNINGS,
                        materials, lists));

        Review review = build(GdriveImportStatus.COMPLETED_WITH_WARNINGS, sections);

        assertThat(review.verdict()).isEqualTo(Review.SUCCESS_WITH_WARNINGS);
        assertThat(find(review, "datesPresent").result()).isEqualTo(Checkpoint.Result.WARNED);
        assertThat(review.score().checkpointsWarned()).isEqualTo(1);
        assertThat(review.problems()).extracting(Problem::code)
                .containsExactlyInAnyOrder(ReportCodes.PURCHASE_WITHOUT_DATE, ProblemCatalog.CHECKPOINT_WARNED);
        assertThat(review.problems()).allMatch(p -> p.severity() == Problem.Severity.WARNING);
    }

    @Test
    void verdictPartialWhenASectionFailedButEstimateFinished() {
        List<ReviewInput.SectionResult> sections = replace(allCompleted(),
                new ReviewInput.SectionResult(GdriveImportSectionCode.DELIVERIES, GdriveImportSectionStatus.FAILED,
                        null, 0, 0, 0, 0, "error.gdriveImport.sectionFailed", null));

        Review review = build(GdriveImportStatus.COMPLETED_WITH_WARNINGS, sections);

        assertThat(review.verdict()).isEqualTo(Review.PARTIAL);
        assertThat(review.checkpoints().stream().filter(c -> c.section() == GdriveImportSectionCode.DELIVERIES))
                .hasSize(5).allMatch(c -> c.result() == Checkpoint.Result.SKIPPED);
        assertThat(review.problems()).hasSize(1);
        Problem p = review.problems().get(0);
        assertThat(p.code()).isEqualTo(ReportCodes.SECTION_FAILED);
        assertThat(p.severity()).isEqualTo(Problem.Severity.ERROR);
        assertThat(p.actionCode()).isEqualTo("retryImport");
        assertThat(p.params()).containsEntry("failureCode", "error.gdriveImport.sectionFailed");
    }

    @Test
    void verdictFailedWhenEstimateDidNotFinish() {
        List<ReviewInput.SectionResult> sections = new ArrayList<>(allCompleted());
        sections.replaceAll(s -> switch (s.code()) {
            case ESTIMATE -> new ReviewInput.SectionResult(s.code(), GdriveImportSectionStatus.FAILED, null, 0, 0,
                    0, 0, "error.gdriveImport.parseFailed", null);
            case OFFER, ANNEXES, SCHEDULE, WORK_REPORTS, PAYMENTS -> new ReviewInput.SectionResult(s.code(),
                    GdriveImportSectionStatus.SKIPPED, null, 0, 0, 0, 0, "dependencyFailed:ESTIMATE", null);
            default -> s;
        });

        Review review = build(GdriveImportStatus.FAILED, sections);

        assertThat(review.verdict()).isEqualTo(Review.FAILED);
        assertThat(review.problems().get(0).code()).isEqualTo(ReportCodes.SECTION_FAILED);
        assertThat(review.problems()).extracting(Problem::code).contains(ReportCodes.DEPENDENCY_FAILED);
        Problem dependency = review.problems().stream()
                .filter(p -> p.section() == GdriveImportSectionCode.OFFER).findFirst().orElseThrow();
        assertThat(dependency.params()).containsEntry("dependency", "ESTIMATE");
    }

    @Test
    void verdictCancelled() {
        List<ReviewInput.SectionResult> sections = new ArrayList<>(allCompleted());
        sections.replaceAll(s -> s.code().ordinal() >= GdriveImportSectionCode.TEAM.ordinal()
                ? new ReviewInput.SectionResult(s.code(), GdriveImportSectionStatus.SKIPPED, null, 0, 0, 0, 0,
                        "jobEnded", null)
                : s);

        Review review = build(GdriveImportStatus.CANCELLED, sections);

        assertThat(review.verdict()).isEqualTo(Review.CANCELLED);
        assertThat(review.problems()).as("sections ended by cancel are not problems").isEmpty();
    }

    // ---------------------------------------------------------------------------------- problems and money

    @Test
    void unmatchedWorksAreGroupedWithTheSummedLostValueAndRows() {
        Map<String, Object> lists = Map.of(ReportCodes.UNMATCHED_WORKS, List.of(
                Map.of("sheet", "Oferta", "row", 12, "params", Map.of("value", 100.50)),
                Map.of("sheet", "Oferta", "row", 30, "params", Map.of("value", 200))));
        List<ReviewInput.SectionResult> sections = replace(allCompleted(),
                section(GdriveImportSectionCode.ESTIMATE, GdriveImportSectionStatus.COMPLETED_WITH_WARNINGS,
                        passing(GdriveImportSectionCode.ESTIMATE), lists));

        Review review = build(GdriveImportStatus.COMPLETED_WITH_WARNINGS, sections);

        assertThat(review.problems()).hasSize(1);
        Problem p = review.problems().get(0);
        assertThat(p.no()).isEqualTo(1);
        assertThat(p.severity()).isEqualTo(Problem.Severity.ERROR);
        assertThat(p.items()).isEqualTo(2);
        assertThat(p.amount()).isEqualByComparingTo("300.50");
        assertThat(p.rows()).containsExactly(new Problem.RowRef("Oferta", 12), new Problem.RowRef("Oferta", 30));
        assertThat(p.actionCode()).isEqualTo("reviewUnmatchedWork");
        assertThat(review.verdict()).isEqualTo(Review.SUCCESS_WITH_WARNINGS);
    }

    @Test
    void cutListUsesTheRealCountFromListTotals() {
        Map<String, Object> part = new LinkedHashMap<>();
        part.put("checkpoints", passing(GdriveImportSectionCode.ROOMS));
        part.put("lists", Map.of(ReportCodes.UNMAPPED_METRIC, List.of(Map.of("sheet", "Wymiary", "row", 3))));
        part.put("listTotals", Map.of(ReportCodes.UNMAPPED_METRIC, 40));
        List<ReviewInput.SectionResult> sections = replace(allCompleted(), new ReviewInput.SectionResult(
                GdriveImportSectionCode.ROOMS, GdriveImportSectionStatus.COMPLETED, 5, 5, 0, 0, 0, null, part));

        Review review = build(GdriveImportStatus.COMPLETED_WITH_WARNINGS, sections);

        assertThat(review.problems().get(0).items()).isEqualTo(40);
        assertThat(review.problems().get(0).rows()).hasSize(1);
    }

    @Test
    void generatedAndActivatedVersionGivesAnInformationalProblemThatKeepsTheVerdict() {
        Map<String, Object> part = new LinkedHashMap<>();
        part.put("checkpoints", passing(GdriveImportSectionCode.ROOMS));
        part.put("lists", Map.of());
        part.put("scriptVersion", Map.of("group", "WYMIARY", "versionId", 7, "versionNo", 3, "attemptsTried", 2,
                "generatedVersionId", 7, "generatedVersionNo", 3, "generationOutcome", "ACTIVATED"));
        List<ReviewInput.SectionResult> sections = replace(allCompleted(), new ReviewInput.SectionResult(
                GdriveImportSectionCode.ROOMS, GdriveImportSectionStatus.COMPLETED, 5, 5, 0, 0, 0, null, part));

        Review review = build(GdriveImportStatus.COMPLETED, sections);

        assertThat(review.problems()).hasSize(1);
        Problem p = review.problems().get(0);
        assertThat(p.code()).isEqualTo(ProblemCatalog.SCRIPT_VERSION_GENERATED);
        assertThat(p.severity()).isEqualTo(Problem.Severity.INFO);
        assertThat(p.params()).containsEntry("versionNo", 3);
        assertThat(review.verdict()).isEqualTo(Review.SUCCESS);
    }

    @Test
    void failedGenerationGivesNoProblem() {
        Map<String, Object> part = new LinkedHashMap<>();
        part.put("checkpoints", passing(GdriveImportSectionCode.ROOMS));
        part.put("lists", Map.of());
        part.put("scriptVersion", Map.of("group", "WYMIARY", "attemptsTried", 3, "generatedVersionId", 8,
                "generationOutcome", "FAILED"));
        List<ReviewInput.SectionResult> sections = replace(allCompleted(), new ReviewInput.SectionResult(
                GdriveImportSectionCode.ROOMS, GdriveImportSectionStatus.COMPLETED, 5, 5, 0, 0, 0, null, part));

        assertThat(build(GdriveImportStatus.COMPLETED, sections).problems()).isEmpty();
    }

    @Test
    void failedMoneyCheckGivesAMoneyProblemAndTheComparedFigures() {
        List<Map<String, Object>> estimate = passing(GdriveImportSectionCode.ESTIMATE);
        estimate.replaceAll(c -> "totalMatchesSuma".equals(c.get("code"))
                ? money("totalMatchesSuma", "1000.00", "1250.00") : c);
        List<ReviewInput.SectionResult> sections = replace(allCompleted(),
                section(GdriveImportSectionCode.ESTIMATE, GdriveImportSectionStatus.COMPLETED, estimate, Map.of()));

        Review review = build(GdriveImportStatus.COMPLETED_WITH_WARNINGS, sections);

        assertThat(find(review, "totalMatchesSuma").result()).isEqualTo(Checkpoint.Result.FAILED);
        assertThat(review.verdict()).isEqualTo(Review.PARTIAL);
        Review.MoneyCheck mc = review.moneyChecks().stream().filter(m -> m.code().equals("estimateTotal"))
                .findFirst().orElseThrow();
        assertThat(mc.expected()).isEqualByComparingTo("1000.00");
        assertThat(mc.actual()).isEqualByComparingTo("1250.00");
        assertThat(mc.difference()).isEqualByComparingTo("250.00");
        Problem p = review.problems().get(0);
        assertThat(p.code()).isEqualTo(ProblemCatalog.MONEY_CHECK_FAILED);
        assertThat(p.amount()).isEqualByComparingTo("250.00");
        assertThat(p.actionCode()).isEqualTo("reviewTotals");
    }

    @Test
    void problemsAreOrderedErrorsFirstThenSectionThenImpact() {
        Map<String, Object> roomsLists = Map.of(ReportCodes.HEADER_FALLBACK,
                List.of(Map.of("sheet", "Wymiary", "row", 1)));
        Map<String, Object> estimateLists = Map.of(
                ReportCodes.PRICE_DIFFERENCE, List.of(Map.of("sheet", "Oferta", "row", 4,
                        "params", Map.of("difference", -5))),
                ReportCodes.UNMATCHED_WORKS, List.of(Map.of("sheet", "Oferta", "row", 9,
                        "params", Map.of("value", 10))));
        List<ReviewInput.SectionResult> sections = replace(replace(allCompleted(),
                section(GdriveImportSectionCode.ROOMS, GdriveImportSectionStatus.COMPLETED,
                        passing(GdriveImportSectionCode.ROOMS), roomsLists)),
                section(GdriveImportSectionCode.ESTIMATE, GdriveImportSectionStatus.COMPLETED,
                        passing(GdriveImportSectionCode.ESTIMATE), estimateLists));

        Review review = build(GdriveImportStatus.COMPLETED_WITH_WARNINGS, sections);

        assertThat(review.problems()).extracting(Problem::code).containsExactly(
                ReportCodes.UNMATCHED_WORKS, ReportCodes.HEADER_FALLBACK, ReportCodes.PRICE_DIFFERENCE);
        assertThat(review.problems()).extracting(Problem::no).containsExactly(1, 2, 3);
    }

    @Test
    void reviewMapHasTheFrontendShape() {
        Map<String, Object> map = build(GdriveImportStatus.COMPLETED, allCompleted()).toMap();

        assertThat(map).containsOnlyKeys("verdict", "score", "checkpoints", "problems", "moneyChecks");
        @SuppressWarnings("unchecked")
        Map<String, Object> score = (Map<String, Object>) map.get("score");
        assertThat(score).containsKeys("itemsTotal", "itemsSucceeded", "itemsWarned",
                "itemsSkipped", "itemsFailed", "checkpointsTotal", "checkpointsPassed", "checkpointsWarned",
                "checkpointsFailed");
    }
}
