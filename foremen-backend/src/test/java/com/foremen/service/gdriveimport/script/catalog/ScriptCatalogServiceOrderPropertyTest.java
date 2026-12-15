package com.foremen.service.gdriveimport.script.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

import com.foremen.dao.model.ScriptVersionStatus;
import com.foremen.service.gdriveimport.script.catalog.ScriptCatalogService.Candidate;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Tag;

/**
 * Property 1 (FOR-05-04c): Attempt order is a permutation driven only by success count and recency.
 *
 * <p>For any set of versions with distinct ids and version numbers, {@link ScriptCatalogService#order} returns
 * exactly the {@code ACTIVE} candidates, each once; the project's last successful version (when active) comes
 * first; the rest are ordered by descending success count then ascending version number; and the result does
 * not depend on the input order.
 *
 * <p>Feature: FOR-05-04c-gdrive-import-scripts-and-section-actions, Property 1
 *
 * <p><b>Validates: Requirements 2.1</b>
 */
@Tag("Feature: FOR-05-04c-gdrive-import-scripts-and-section-actions, Property 1")
class ScriptCatalogServiceOrderPropertyTest {

    @Provide
    Arbitrary<List<Candidate>> candidateLists() {
        return Arbitraries.integers().between(0, 12).flatMap(n -> {
            Arbitrary<Integer> success = Arbitraries.integers().between(0, 5);
            Arbitrary<ScriptVersionStatus> status = Arbitraries.of(ScriptVersionStatus.values());
            return Arbitraries.integers().between(0, 5).list().ofSize(n).flatMap(ok ->
                    status.list().ofSize(n).map(st -> {
                        List<Candidate> list = new ArrayList<>();
                        for (int i = 0; i < n; i++) {
                            list.add(new Candidate(100L + i, i + 1, ok.get(i), st.get(i)));
                        }
                        return list;
                    }));
        });
    }

    @Property(tries = 200)
    void orderIsPermutationOfActiveDrivenBySuccessAndRecency(@ForAll("candidateLists") List<Candidate> input,
            @ForAll long pick, @ForAll long seed) {
        Long lastId = input.isEmpty() || pick % 4 == 0 ? null : input.get((int) Math.floorMod(pick, input.size())).id();

        List<Candidate> result = ScriptCatalogService.order(input, lastId);

        List<Candidate> active = input.stream().filter(c -> c.status() == ScriptVersionStatus.ACTIVE).toList();
        // permutation of the ACTIVE candidates, no duplicates
        assertThat(result).containsExactlyInAnyOrderElementsOf(active);

        // last successful active version first
        boolean lastIsActive = lastId != null && active.stream().anyMatch(c -> lastId.equals(c.id()));
        List<Candidate> rest = result;
        if (lastIsActive) {
            assertThat(result.get(0).id()).isEqualTo(lastId);
            rest = result.subList(1, result.size());
        }
        // remainder by success desc, version asc
        List<Candidate> expectedRest = new ArrayList<>(rest);
        expectedRest.sort(Comparator.comparingInt(Candidate::successCount).reversed()
                .thenComparingInt(Candidate::versionNo));
        assertThat(rest).containsExactlyElementsOf(expectedRest);

        // independent of input order
        List<Candidate> shuffled = new ArrayList<>(input);
        Collections.shuffle(shuffled, new Random(seed));
        assertThat(ScriptCatalogService.order(shuffled, lastId)).containsExactlyElementsOf(result);
    }
}
