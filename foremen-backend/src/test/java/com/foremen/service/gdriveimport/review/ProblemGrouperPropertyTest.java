package com.foremen.service.gdriveimport.review;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.foremen.dao.model.GdriveImportSectionStatus;
import com.foremen.dao.model.GdriveImportStatus;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.report.ReportCodes;
import com.foremen.service.gdriveimport.validate.Tolerances;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Assume;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Combinators;

/**
 * FOR-05-04b task 4.12a - properties of the problem list and the score.
 *
 * <p><b>Validates: Requirements 22.3, 22.5</b>
 */
class ProblemGrouperPropertyTest {

    private static final List<String> CODES = List.of(ReportCodes.UNMATCHED_WORKS, ReportCodes.PRICE_DIFFERENCE,
            ReportCodes.HEADER_FALLBACK, ReportCodes.ROOM_NAME_DUPLICATE, ReportCodes.PAYMENT_ROW_SKIPPED,
            ReportCodes.PURCHASE_WITHOUT_DATE, ReportCodes.WORKER_AMBIGUOUS);

    @Provide
    Arbitrary<RawProblem> raws() {
        return Combinators.combine(
                Arbitraries.of(CODES),
                Arbitraries.of(GdriveImportSectionCode.values()),
                Arbitraries.integers().between(1, 30),
                Arbitraries.integers().between(0, 100000).map(i -> BigDecimal.valueOf(i, 2)).injectNull(0.3),
                Arbitraries.integers().between(0, 3))
                .as((code, section, items, amount, rowCount) -> new RawProblem(code, section,
                        ProblemCatalog.severity(code), null, Map.of(),
                        java.util.stream.IntStream.range(0, rowCount)
                                .mapToObj(i -> new Problem.RowRef("S", i + 1)).toList(),
                        amount, items));
    }

    @Property
    void problemsAreNumberedFromOneWithoutGaps(@ForAll("lists") List<RawProblem> raws) {
        List<Problem> problems = ProblemGrouper.group(raws);
        for (int i = 0; i < problems.size(); i++) {
            assertThat(problems.get(i).no()).isEqualTo(i + 1);
        }
        assertThat(problems.size()).isLessThanOrEqualTo(ProblemGrouper.MAX_PROBLEMS);
    }

    @Provide
    Arbitrary<List<RawProblem>> lists() {
        return raws().list().ofMaxSize(300);
    }

    @Property
    void problemsAreOrderedBySeveritySectionAndImpact(@ForAll("lists") List<RawProblem> raws) {
        List<Problem> problems = ProblemGrouper.group(raws).stream()
                .filter(p -> !ProblemCatalog.MORE_PROBLEMS.equals(p.code())).toList();
        for (int i = 1; i < problems.size(); i++) {
            Problem a = problems.get(i - 1);
            Problem b = problems.get(i);
            int sev = Integer.compare(a.severity().ordinal(), b.severity().ordinal());
            assertThat(sev).isLessThanOrEqualTo(0);
            if (sev == 0) {
                int sec = Integer.compare(a.section().ordinal(), b.section().ordinal());
                assertThat(sec).isLessThanOrEqualTo(0);
                if (sec == 0) {
                    BigDecimal aa = a.amount() == null ? BigDecimal.ZERO : a.amount();
                    BigDecimal ba = b.amount() == null ? BigDecimal.ZERO : b.amount();
                    assertThat(aa.compareTo(ba)).isGreaterThanOrEqualTo(0);
                }
            }
        }
    }

    @Provide
    Arbitrary<List<RawProblem>> smallLists() {
        return raws().list().ofMaxSize(40);
    }

    @Provide
    Arbitrary<List<RawProblem>> largeLists() {
        return raws().list().ofMinSize(250).ofMaxSize(300);
    }

    @Property
    void identicalProblemsAreGroupedAndImpactIsSummed(@ForAll("smallLists") List<RawProblem> raws) {
        Set<String> keys = raws.stream().map(r -> r.code() + "|" + r.section()).collect(Collectors.toSet());
        Assume.that(keys.size() < ProblemGrouper.MAX_PROBLEMS);
        List<Problem> problems = ProblemGrouper.group(raws);
        assertThat(problems).hasSize(keys.size());
        int rawItems = raws.stream().mapToInt(RawProblem::items).sum();
        assertThat(problems.stream().mapToInt(p -> p.items() == null ? 0 : p.items()).sum()).isEqualTo(rawItems);
        BigDecimal rawAmount = raws.stream().map(RawProblem::amount).filter(a -> a != null)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(problems.stream().map(Problem::amount).filter(a -> a != null)
                .reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo(rawAmount);
    }

    @Property
    void overTheCapTheRestIsSummarizedAsMoreProblems(@ForAll("largeLists") List<RawProblem> raws) {
        Set<String> keys = raws.stream().map(r -> r.code() + "|" + r.section()).collect(Collectors.toSet());
        Assume.that(keys.size() > ProblemGrouper.MAX_PROBLEMS);
        List<Problem> problems = ProblemGrouper.group(raws);
        assertThat(problems).hasSize(ProblemGrouper.MAX_PROBLEMS);
        Problem last = problems.get(problems.size() - 1);
        assertThat(last.code()).isEqualTo(ProblemCatalog.MORE_PROBLEMS);
        assertThat(last.params().get("count")).isEqualTo(keys.size() - (ProblemGrouper.MAX_PROBLEMS - 1));
    }

    @Property
    void scoreEqualsTheSumOfTheSectionCounters(
            @ForAll("counters") List<int[]> counters) {
        List<ReviewInput.SectionResult> sections = new java.util.ArrayList<>();
        GdriveImportSectionCode[] codes = GdriveImportSectionCode.values();
        int total = 0;
        int ok = 0;
        int warned = 0;
        int skipped = 0;
        int failed = 0;
        for (int i = 0; i < counters.size() && i < codes.length; i++) {
            int[] c = counters.get(i);
            sections.add(new ReviewInput.SectionResult(codes[i], GdriveImportSectionStatus.COMPLETED, c[0] + c[1] + c[2] + c[3],
                    c[0], c[1], c[2], c[3], null, null));
            total += c[0] + c[1] + c[2] + c[3];
            ok += c[0];
            warned += c[1];
            skipped += c[2];
            failed += c[3];
        }
        Review review = new ReviewBuilder(Tolerances.defaults())
                .build(new ReviewInput(GdriveImportStatus.COMPLETED, sections, "PLN"));
        assertThat(review.score().itemsTotal()).isEqualTo(total);
        assertThat(review.score().itemsSucceeded()).isEqualTo(ok);
        assertThat(review.score().itemsWarned()).isEqualTo(warned);
        assertThat(review.score().itemsSkipped()).isEqualTo(skipped);
        assertThat(review.score().itemsFailed()).isEqualTo(failed);
        assertThat(review.score().checkpointsTotal()).isEqualTo(review.checkpoints().size());
        for (int i = 0; i < review.problems().size(); i++) {
            assertThat(review.problems().get(i).no()).isEqualTo(i + 1);
        }
    }

    @Provide
    Arbitrary<List<int[]>> counters() {
        return Arbitraries.integers().between(0, 50).array(int[].class).ofSize(4).list().ofMinSize(1).ofMaxSize(11);
    }
}
