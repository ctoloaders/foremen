package com.foremen.service.gdriveimport.review;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import com.foremen.dao.model.GdriveImportSectionStatus;
import com.foremen.dao.model.GdriveImportStatus;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.review.ReviewInput.SectionResult;
import com.foremen.service.gdriveimport.validate.Tolerances;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * FOR-05-04c task 18.4 - Property 13: NOT_APPLICABLE checkpoints do not change the score or the verdict.
 *
 * <p><b>Validates: Requirements 28.6</b>
 */
class ReviewBuilderNotApplicablePropertyTest {

    private final ReviewBuilder builder = new ReviewBuilder(Tolerances.defaults());

    @Provide
    Arbitrary<Long> seeds() {
        return Arbitraries.longs();
    }

    @Property(tries = 300)
    void notApplicableCheckpointsChangeNeitherScoreNorVerdict(@ForAll("seeds") long seed) {
        Random rnd = new Random(seed);
        List<SectionResult> base = new ArrayList<>();
        List<SectionResult> withNa = new ArrayList<>();
        int added = 0;
        for (GdriveImportSectionCode code : GdriveImportSectionCode.ordered()) {
            List<Map<String, Object>> stored = new ArrayList<>();
            List<Map<String, Object>> storedWithNa = new ArrayList<>();
            for (CheckpointCatalog.Definition d : CheckpointCatalog.forSection(code)) {
                if (rnd.nextInt(3) == 0) {
                    // absent from the base list; NOT_APPLICABLE in the other
                    if (rnd.nextBoolean()) {
                        Map<String, Object> na = new LinkedHashMap<>();
                        na.put("code", d.code());
                        na.put("result", Checkpoint.Result.NOT_APPLICABLE.name());
                        storedWithNa.add(na);
                        added++;
                    }
                    continue;
                }
                Map<String, Object> cp = new LinkedHashMap<>();
                int total = rnd.nextInt(6);
                cp.put("code", d.code());
                cp.put("passed", rnd.nextInt(total + 1));
                cp.put("total", total);
                stored.add(cp);
                storedWithNa.add(cp);
            }
            GdriveImportSectionStatus status = rnd.nextBoolean() ? GdriveImportSectionStatus.COMPLETED
                    : GdriveImportSectionStatus.COMPLETED_WITH_WARNINGS;
            base.add(result(code, status, stored));
            withNa.add(result(code, status, storedWithNa));
        }
        GdriveImportStatus job = rnd.nextBoolean() ? GdriveImportStatus.COMPLETED
                : GdriveImportStatus.COMPLETED_WITH_WARNINGS;

        Review without = builder.build(new ReviewInput(job, base, "PLN"));
        Review with = builder.build(new ReviewInput(job, withNa, "PLN"));

        assertThat(with.checkpoints().stream().filter(c -> c.result() == Checkpoint.Result.NOT_APPLICABLE).count())
                .isEqualTo(added);
        assertThat(with.score()).isEqualTo(without.score());
        assertThat(with.verdict()).isEqualTo(without.verdict());
    }

    private static SectionResult result(GdriveImportSectionCode code, GdriveImportSectionStatus status,
                                        List<Map<String, Object>> checkpoints) {
        Map<String, Object> part = new LinkedHashMap<>();
        part.put("checkpoints", checkpoints);
        part.put("lists", Map.of());
        return new SectionResult(code, status, 5, 5, 0, 0, 0, null, part);
    }
}
