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
 * FOR-05-04c task 20.2 - one {@code validatorMinorDeviation} entry and nothing else gives
 * {@code SUCCESS_WITH_WARNINGS}; without the entry the same job is {@code SUCCESS}.
 *
 * <p><b>Validates: Requirements 23.2, 23.3</b>
 *
 * <p>Repeatability: pure in-memory fixtures, no setup or teardown.
 */
class ReviewBuilderMinorDeviationTest {

    private final ReviewBuilder builder = new ReviewBuilder(Tolerances.defaults());

    private static List<Map<String, Object>> passing(GdriveImportSectionCode code) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (CheckpointCatalog.Definition d : CheckpointCatalog.forSection(code)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", d.code());
            switch (d.kind()) {
                case MONEY -> {
                    m.put("passed", 1);
                    m.put("total", 1);
                    m.put("params", Map.of("expected", new BigDecimal("1000.00"), "actual", new BigDecimal("1000.00")));
                }
                case ZERO_EXPECTED, ZERO_EXPECTED_FAILS -> {
                    m.put("passed", 0);
                    m.put("total", 0);
                }
                default -> {
                    m.put("passed", 5);
                    m.put("total", 5);
                }
            }
            out.add(m);
        }
        return out;
    }

    private Review build(Map<String, Object> estimateLists) {
        List<ReviewInput.SectionResult> sections = new ArrayList<>();
        for (GdriveImportSectionCode c : GdriveImportSectionCode.ordered()) {
            Map<String, Object> part = new LinkedHashMap<>();
            part.put("checkpoints", passing(c));
            part.put("lists", c == GdriveImportSectionCode.ESTIMATE ? estimateLists : Map.of());
            sections.add(new ReviewInput.SectionResult(c, GdriveImportSectionStatus.COMPLETED, 5, 5, 0, 0, 0, null,
                    part));
        }
        return builder.build(new ReviewInput(GdriveImportStatus.COMPLETED, sections, "PLN"));
    }

    @Test
    void oneMinorDeviationEntryGivesSuccessWithWarnings() {
        Map<String, Object> entry = Map.of("sheet", "Oferta", "row", 12, "params", Map.of(
                "validator", "ofertaVsSumaTotal", "subject", "linesSum",
                "expected", new BigDecimal("1000.00"), "actual", new BigDecimal("1005.00"),
                "difference", new BigDecimal("5.00"), "amount", new BigDecimal("5.00")));

        Review review = build(Map.of(ReportCodes.VALIDATOR_MINOR_DEVIATION, List.of(entry)));

        assertThat(review.verdict()).isEqualTo(Review.SUCCESS_WITH_WARNINGS);
        assertThat(review.problems()).extracting(Problem::code).containsExactly(ReportCodes.VALIDATOR_MINOR_DEVIATION);
        assertThat(review.problems()).allMatch(p -> p.severity() == Problem.Severity.WARNING);
        assertThat(review.score().checkpointsWarned()).isZero();
        assertThat(review.score().checkpointsFailed()).isZero();
    }

    @Test
    void withoutTheEntryTheSameJobIsSuccess() {
        assertThat(build(Map.of()).verdict()).isEqualTo(Review.SUCCESS);
    }
}
