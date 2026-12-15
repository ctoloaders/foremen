package com.foremen.service.gdriveimport.section;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Feature: FOR-05-04c, Property 4: a tagged record is deleted by that section's delete step if and only
 * if it is not edited after its owning job finished.
 *
 * <p><b>Validates: Requirements 13.1, 13.2, 13.4, 16.1</b>
 */
class EditedAfterImportPartitionerPropertyTest {

    private static final LocalDateTime BASE = LocalDateTime.of(2026, 1, 1, 0, 0);

    /** jobId (null = untagged), job finishedAt offset (null = unfinished), updatedDate offset (null = never updated). */
    record Rec(int idx, Long jobId, Long finishedOffset, Long updatedOffset) {
        LocalDateTime finished() {
            return finishedOffset == null ? null : BASE.plusSeconds(finishedOffset);
        }

        LocalDateTime updated() {
            return updatedOffset == null ? null : BASE.plusSeconds(updatedOffset);
        }
    }

    @Provide
    Arbitrary<List<Rec>> records() {
        Arbitrary<Long> jobIds = Arbitraries.longs().between(1, 4).injectNull(0.15);
        Arbitrary<Long> offsets = Arbitraries.longs().between(0, 20).injectNull(0.1);
        // one finishedAt per job id (job 4 never finished), shared by all records of that job
        Long[] finishedByJob = {null, 3L, 7L, 10L, null};
        Arbitrary<Rec> rec = Combinators.combine(jobIds, offsets)
                .as((j, u) -> new Rec(0, j, j == null ? null : finishedByJob[j.intValue()], u));
        return rec.list().ofMaxSize(30).map(raw -> {
            List<Rec> out = new java.util.ArrayList<>();
            for (int i = 0; i < raw.size(); i++) {
                Rec r = raw.get(i);
                out.add(new Rec(i, r.jobId(), r.finishedOffset(), r.updatedOffset()));
            }
            return out;
        });
    }

    @Property
    void deletedIffNotEditedAfterOwnJobFinished(@ForAll("records") List<Rec> records) {
        Map<Long, LocalDateTime> finishedByJob = new HashMap<>();
        for (Rec r : records) {
            if (r.jobId() != null) {
                finishedByJob.put(r.jobId(), r.finished());
            }
        }

        var p = EditedAfterImportPartitioner.partition(records, Rec::jobId, Rec::updated, finishedByJob::get);

        for (Rec r : records) {
            boolean tagged = r.jobId() != null;
            boolean deletable = tagged && r.finished() != null
                    && (r.updated() == null || !r.updated().isAfter(r.finished()));
            assertThat(p.toDelete().contains(r)).as("toDelete %s", r).isEqualTo(deletable);
            assertThat(p.kept().contains(r)).as("kept %s", r).isEqualTo(tagged && !deletable);
        }
        // untagged records never appear, partitions are disjoint and keep input order
        assertThat(java.util.Collections.disjoint(p.toDelete(), p.kept())).isTrue();
        assertThat(p.toDelete()).isSortedAccordingTo(java.util.Comparator.comparingInt(Rec::idx));
        assertThat(p.kept()).isSortedAccordingTo(java.util.Comparator.comparingInt(Rec::idx));
    }
}
