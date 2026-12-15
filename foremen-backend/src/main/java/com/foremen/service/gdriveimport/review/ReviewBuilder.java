package com.foremen.service.gdriveimport.review;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.foremen.dao.model.GdriveImportSectionStatus;
import com.foremen.dao.model.GdriveImportStatus;
import com.foremen.service.gdriveimport.GdriveImportErrors;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.report.ReportCodes;
import com.foremen.service.gdriveimport.review.ReviewInput.SectionResult;
import com.foremen.service.gdriveimport.validate.Tolerances;

/**
 * FOR-05-04b (Requirements 22.1 - 22.7; design B13) - computes the review of a finished job: the fixed
 * checkpoints of every section with their results, the score, the verdict, the numbered problems and the
 * money checks. Built only from the data of the job; no AI call. Pure: no I/O, no Spring.
 *
 * <p>Sources of the problems: every entry of the report {@code lists} (grouped per code and section, the
 * impact is the entry count and, for money codes, the summed amount), every {@code WARNED} or
 * {@code FAILED} checkpoint ({@code moneyCheckFailed} for a failed money check) and every failed or
 * dependency-skipped section.
 *
 * <p>Checkpoints: a section that was skipped or cancelled lists its whole fixed list as {@code SKIPPED}; a
 * failed section lists what it stored and the rest as {@code SKIPPED}; a completed section lists what it
 * stored. Codes outside the catalog are ignored.
 */
public class ReviewBuilder {

    public static final String DEFAULT_CURRENCY = "PLN";

    private final Tolerances tolerances;

    public ReviewBuilder(Tolerances tolerances) {
        this.tolerances = tolerances;
    }

    public Review build(ReviewInput input) {
        String currency = input.currency() == null || input.currency().isBlank()
                ? DEFAULT_CURRENCY : input.currency();
        List<SectionResult> sections = new ArrayList<>(input.sections());
        sections.sort(Comparator.comparingInt(s -> s.code().ordinal()));

        List<Checkpoint> checkpoints = new ArrayList<>();
        for (SectionResult s : sections) {
            checkpoints.addAll(checkpointsOf(s));
        }
        Review.Score score = score(sections, checkpoints);
        List<Review.MoneyCheck> moneyChecks = moneyChecks(checkpoints);

        List<RawProblem> raw = new ArrayList<>();
        for (SectionResult s : sections) {
            raw.addAll(listProblems(s));
            raw.addAll(sectionProblems(s));
            raw.addAll(scriptVersionProblems(s));
        }
        for (Checkpoint c : checkpoints) {
            checkpointProblem(c).ifPresent(raw::add);
        }
        raw.addAll(decisionProblems(input.decisions()));
        List<Problem> problems = ProblemGrouper.group(raw);

        String verdict = verdict(input.jobStatus(), sections, checkpoints, score, problems);
        return new Review(verdict, score, List.copyOf(checkpoints), problems, moneyChecks, currency);
    }

    // ---------------------------------------------------------------------------------------- checkpoints

    private List<Checkpoint> checkpointsOf(SectionResult s) {
        List<CheckpointCatalog.Definition> defs = CheckpointCatalog.forSection(s.code());
        List<Checkpoint> out = new ArrayList<>();
        if (s.status() == GdriveImportSectionStatus.SKIPPED || s.status() == GdriveImportSectionStatus.CANCELLED) {
            defs.forEach(d -> out.add(CheckpointCatalog.skipped(d)));
            return out;
        }
        boolean completed = s.status() == GdriveImportSectionStatus.COMPLETED
                || s.status() == GdriveImportSectionStatus.COMPLETED_WITH_WARNINGS;
        List<Map<String, Object>> stored = maps(s.part() == null ? null : s.part().get("checkpoints"));
        for (CheckpointCatalog.Definition d : defs) {
            boolean found = false;
            for (Map<String, Object> c : stored) {
                if (d.code().equals(c.get("code"))) {
                    found = true;
                    out.add(CheckpointCatalog.evaluate(d, intOf(c.get("passed")), intOf(c.get("total")),
                            params(c.get("params")), tolerances,
                            c.get("result") == null ? null : c.get("result").toString()));
                }
            }
            if (!found && !completed) {
                out.add(CheckpointCatalog.skipped(d));
            }
        }
        return out;
    }

    private static Review.Score score(List<SectionResult> sections, List<Checkpoint> checkpoints) {
        int total = 0;
        int succeeded = 0;
        int warned = 0;
        int skipped = 0;
        int failed = 0;
        for (SectionResult s : sections) {
            total += s.total() == null ? 0 : s.total();
            succeeded += s.succeeded();
            warned += s.warned();
            skipped += s.skipped();
            failed += s.failed();
        }
        // NOT_APPLICABLE checkpoints (Requirement 28.6) stay outside the total.
        int applicable = (int) checkpoints.stream().filter(c -> c.result() != Checkpoint.Result.NOT_APPLICABLE)
                .count();
        int passed = count(checkpoints, Checkpoint.Result.PASSED);
        int cpWarned = count(checkpoints, Checkpoint.Result.WARNED);
        int cpFailed = count(checkpoints, Checkpoint.Result.FAILED);
        return new Review.Score(total, succeeded, warned, skipped, failed, applicable, passed, cpWarned,
                cpFailed);
    }

    private static int count(List<Checkpoint> checkpoints, Checkpoint.Result result) {
        return (int) checkpoints.stream().filter(c -> c.result() == result).count();
    }

    private static List<Review.MoneyCheck> moneyChecks(List<Checkpoint> checkpoints) {
        List<Review.MoneyCheck> out = new ArrayList<>();
        for (Checkpoint c : checkpoints) {
            CheckpointCatalog.Definition d = CheckpointCatalog.find(c.code()).orElse(null);
            if (d == null || d.kind() != CheckpointCatalog.Kind.MONEY || c.result() == Checkpoint.Result.SKIPPED) {
                continue;
            }
            BigDecimal expected = CheckpointCatalog.number(c.params().get("expected"));
            BigDecimal actual = CheckpointCatalog.number(c.params().get("actual"));
            if (expected != null && actual != null) {
                out.add(new Review.MoneyCheck(d.moneyCheck(), expected, actual, actual.subtract(expected)));
            }
        }
        return List.copyOf(out);
    }

    // ------------------------------------------------------------------------------------------ problems

    private static List<RawProblem> listProblems(SectionResult s) {
        List<RawProblem> out = new ArrayList<>();
        if (s.part() == null || !(s.part().get("lists") instanceof Map<?, ?> lists)) {
            return out;
        }
        Map<String, Object> totals = params(s.part().get("listTotals"));
        for (Map.Entry<?, ?> e : lists.entrySet()) {
            String code = String.valueOf(e.getKey());
            if (ReportCodes.SECTION_FAILED.equals(code) || ReportCodes.DEPENDENCY_FAILED.equals(code)) {
                continue; // reported from the section status
            }
            List<Map<String, Object>> entries = maps(e.getValue());
            if (entries.isEmpty() && !totals.containsKey(code)) {
                continue;
            }
            List<Problem.RowRef> rows = new ArrayList<>();
            BigDecimal amount = null;
            for (Map<String, Object> entry : entries) {
                rows.add(new Problem.RowRef(String.valueOf(entry.getOrDefault("sheet", "")),
                        intOf(entry.get("row"))));
                BigDecimal a = amountOf(code, params(entry.get("params")));
                if (a != null) {
                    amount = amount == null ? a : amount.add(a);
                }
            }
            int items = Math.max(entries.size(), intOf(totals.get(code)));
            out.add(new RawProblem(code, s.code(), ProblemCatalog.severity(code), null, Map.of(), rows, amount,
                    items));
        }
        return out;
    }

    /** The money at stake of one list entry: the lost value, or the absolute difference. */
    private static BigDecimal amountOf(String code, Map<String, Object> params) {
        BigDecimal v = switch (code) {
            case ReportCodes.UNMATCHED_WORKS -> first(params, "value", "amount");
            case ReportCodes.PRICE_DIFFERENCE, ReportCodes.ESTIMATE_TOTAL_MISMATCH -> {
                BigDecimal d = first(params, "difference", "amount");
                yield d == null ? null : d.abs();
            }
            default -> CheckpointCatalog.number(params.get("amount"));
        };
        return v;
    }

    private static BigDecimal first(Map<String, Object> params, String... keys) {
        for (String k : keys) {
            BigDecimal n = CheckpointCatalog.number(params.get(k));
            if (n != null) {
                return n;
            }
        }
        return null;
    }

    /** Requirement 8.2: one informational entry when a version was generated and activated in the job. */
    private static List<RawProblem> scriptVersionProblems(SectionResult s) {
        if (s.part() == null) {
            return List.of();
        }
        Map<String, Object> sv = params(s.part().get("scriptVersion"));
        if (sv.get("generatedVersionId") == null || !"ACTIVATED".equals(sv.get("generationOutcome"))) {
            return List.of();
        }
        Map<String, Object> p = new LinkedHashMap<>();
        if (sv.get("group") != null) {
            p.put("group", sv.get("group"));
        }
        if (sv.get("generatedVersionNo") != null) {
            p.put("versionNo", sv.get("generatedVersionNo"));
        }
        return List.of(new RawProblem(ProblemCatalog.SCRIPT_VERSION_GENERATED, s.code(), Problem.Severity.INFO,
                null, p, List.of(), null, null));
    }

    /** Requirements 25.6 and 25.10: one informational problem per resolved decision. */
    private static List<RawProblem> decisionProblems(List<ReviewInput.ResolvedDecision> decisions) {
        List<RawProblem> out = new ArrayList<>();
        for (ReviewInput.ResolvedDecision d : decisions) {
            boolean money = ProblemCatalog.DECISION_ESTIMATE_TOTAL.equals(d.decisionCode());
            if (!money && !ProblemCatalog.DECISION_FLOOR_AREA.equals(d.decisionCode())) {
                continue;
            }
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("chosenCode", d.chosenCode());
            p.put(money ? "chosenAmount" : "chosenValue", d.chosenValue());
            p.put("recommendedCode", d.recommendedCode());
            p.put("recommended", d.chosenCode() != null && d.chosenCode().equals(d.recommendedCode()));
            out.add(new RawProblem(money ? ProblemCatalog.MONEY_DECISION_APPLIED : ProblemCatalog.AREA_DECISION_APPLIED,
                    money ? GdriveImportSectionCode.ESTIMATE : GdriveImportSectionCode.ROOMS, Problem.Severity.INFO,
                    null, p, List.of(), null, null));
        }
        return out;
    }

    private static List<RawProblem> sectionProblems(SectionResult s) {
        if (s.status() == GdriveImportSectionStatus.FAILED) {
            Map<String, Object> p = new LinkedHashMap<>();
            if (s.failureCode() != null) {
                p.put("failureCode", s.failureCode());
            }
            return List.of(new RawProblem(ReportCodes.SECTION_FAILED, s.code(), Problem.Severity.ERROR, null, p,
                    List.of(), null, null));
        }
        if (s.status() == GdriveImportSectionStatus.SKIPPED && s.failureCode() != null
                && s.failureCode().startsWith(GdriveImportErrors.DEPENDENCY_FAILED)) {
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("dependency", s.failureCode().substring(GdriveImportErrors.DEPENDENCY_FAILED.length()));
            return List.of(new RawProblem(ReportCodes.DEPENDENCY_FAILED, s.code(), Problem.Severity.ERROR, null,
                    p, List.of(), null, null));
        }
        return List.of();
    }

    private static java.util.Optional<RawProblem> checkpointProblem(Checkpoint c) {
        if (c.result() != Checkpoint.Result.WARNED && c.result() != Checkpoint.Result.FAILED) {
            return java.util.Optional.empty();
        }
        CheckpointCatalog.Definition d = CheckpointCatalog.find(c.code()).orElse(null);
        boolean money = d != null && d.kind() == CheckpointCatalog.Kind.MONEY;
        boolean zeroExpected = d != null && (d.kind() == CheckpointCatalog.Kind.ZERO_EXPECTED
                || d.kind() == CheckpointCatalog.Kind.ZERO_EXPECTED_FAILS);
        String code = money && c.result() == Checkpoint.Result.FAILED ? ProblemCatalog.MONEY_CHECK_FAILED
                : c.result() == Checkpoint.Result.FAILED ? ProblemCatalog.CHECKPOINT_FAILED
                : ProblemCatalog.CHECKPOINT_WARNED;
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("checkpoint", c.code());
        p.put("passed", c.passed());
        p.put("total", c.total());
        BigDecimal amount = null;
        Integer items = zeroExpected ? c.passed() : Math.max(0, c.total() - c.passed());
        if (money) {
            BigDecimal expected = CheckpointCatalog.number(c.params().get("expected"));
            BigDecimal actual = CheckpointCatalog.number(c.params().get("actual"));
            if (expected != null && actual != null) {
                amount = actual.subtract(expected).abs();
                items = null;
            }
        }
        return java.util.Optional.of(new RawProblem(code, c.section(), ProblemCatalog.severity(code), c.code(), p,
                List.of(), amount, items));
    }

    // -------------------------------------------------------------------------------------------- verdict

    /**
     * Requirement 22.4. {@code CANCELLED} when the job was cancelled; {@code FAILED} when the job failed or
     * {@code ESTIMATE} did not finish; {@code PARTIAL} when a section failed or was skipped, or a
     * checkpoint failed or was skipped; {@code SUCCESS} only when every checkpoint passed and nothing
     * needs a look (no warned or failed item, no problem); otherwise {@code SUCCESS_WITH_WARNINGS}.
     */
    static String verdict(GdriveImportStatus jobStatus, List<SectionResult> sections, List<Checkpoint> checkpoints,
                          Review.Score score, List<Problem> problems) {
        if (jobStatus == GdriveImportStatus.CANCELLED) {
            return Review.CANCELLED;
        }
        boolean estimateFinished = sections.stream().anyMatch(s -> s.code() == GdriveImportSectionCode.ESTIMATE
                && finished(s.status()));
        if (jobStatus == GdriveImportStatus.FAILED || !estimateFinished) {
            return Review.FAILED;
        }
        boolean sectionBroken = sections.stream().anyMatch(s -> !finished(s.status()));
        boolean checkpointBroken = checkpoints.stream().anyMatch(c -> c.result() == Checkpoint.Result.FAILED
                || c.result() == Checkpoint.Result.SKIPPED);
        if (sectionBroken || checkpointBroken) {
            return Review.PARTIAL;
        }
        boolean warnings = score.checkpointsWarned() > 0 || score.itemsWarned() > 0 || score.itemsSkipped() > 0
                || score.itemsFailed() > 0
                || problems.stream().anyMatch(p -> p.severity() != Problem.Severity.INFO)
                || sections.stream().anyMatch(s -> s.status() == GdriveImportSectionStatus.COMPLETED_WITH_WARNINGS);
        return warnings ? Review.SUCCESS_WITH_WARNINGS : Review.SUCCESS;
    }

    private static boolean finished(GdriveImportSectionStatus status) {
        return status == GdriveImportSectionStatus.COMPLETED
                || status == GdriveImportSectionStatus.COMPLETED_WITH_WARNINGS;
    }

    // ----------------------------------------------------------------------------------------- JSON helpers

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> maps(Object o) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (o instanceof List<?> l) {
            for (Object x : l) {
                if (x instanceof Map<?, ?> m) {
                    out.add((Map<String, Object>) m);
                }
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> params(Object o) {
        return o instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    private static int intOf(Object o) {
        return o instanceof Number n ? n.intValue() : 0;
    }
}
