package com.foremen.service.gdriveimport.section;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

/** FOR-05-04b task 4.1a - counters and flush policy (Requirements 21.2, 21.4, 21.5). */
class SectionProgressTest {

    @Test
    void flushesTotalThenEveryTwentyUnitsThenAtTheEnd_withCorrectRemaining() {
        List<SectionProgress.Snapshot> flushes = new ArrayList<>();
        AtomicLong clock = new AtomicLong();
        SectionProgress p = new SectionProgress(flushes::add, 20, 1000, clock::get);

        p.setTotal(45);
        for (int i = 0; i < 45; i++) {
            p.record(i % 5 == 0 ? UnitOutcome.WARNED : i % 7 == 0 ? UnitOutcome.SKIPPED : UnitOutcome.SUCCEEDED);
        }
        p.flush();

        assertThat(flushes).extracting(SectionProgress.Snapshot::done).containsExactly(0, 20, 40, 45);
        for (SectionProgress.Snapshot s : flushes) {
            assertThat(s.total()).isEqualTo(45);
            assertThat(s.succeeded() + s.warned() + s.skipped() + s.failed()).isEqualTo(s.done());
            assertThat(s.remaining()).isEqualTo(45 - s.done());
        }
    }

    @Test
    void flushesAfterOneSecondEvenWithFewUnits() {
        List<SectionProgress.Snapshot> flushes = new ArrayList<>();
        AtomicLong clock = new AtomicLong();
        SectionProgress p = new SectionProgress(flushes::add, 20, 1000, clock::get);
        p.setTotal(100);
        p.record(UnitOutcome.SUCCEEDED);
        assertThat(flushes).hasSize(1);
        clock.addAndGet(1000);
        p.record(UnitOutcome.SUCCEEDED);
        assertThat(flushes).hasSize(2);
        assertThat(flushes.get(1).done()).isEqualTo(2);
    }

    @Test
    void secondaryCounterIsPublishedWithTheNextFlush() {
        List<SectionProgress.Snapshot> flushes = new ArrayList<>();
        SectionProgress p = new SectionProgress(flushes::add, 20);
        p.setTotal(3);
        p.secondary("files", 2, 5);
        p.flush();
        SectionProgress.Snapshot last = flushes.get(flushes.size() - 1);
        assertThat(last.secondaryCode()).isEqualTo("files");
        assertThat(last.secondaryDone()).isEqualTo(2);
        assertThat(last.secondaryTotal()).isEqualTo(5);
    }

    @Test
    void remainingIsUnknownBeforeTheTotal() {
        SectionProgress p = new SectionProgress(s -> { }, 20);
        assertThat(p.snapshot().total()).isNull();
        assertThat(p.snapshot().remaining()).isNull();
    }

    @Test
    void countersAreThreadSafe() throws Exception {
        SectionProgress p = new SectionProgress(s -> { }, 20);
        p.setTotal(800);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        for (int t = 0; t < 8; t++) {
            pool.execute(() -> {
                for (int i = 0; i < 100; i++) {
                    if (i % 4 == 0) {
                        p.recordFailed();
                    } else {
                        p.record(UnitOutcome.SUCCEEDED);
                    }
                }
            });
        }
        pool.shutdown();
        assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        SectionProgress.Snapshot s = p.snapshot();
        assertThat(s.done()).isEqualTo(800);
        assertThat(s.failed()).isEqualTo(200);
        assertThat(s.succeeded()).isEqualTo(600);
        assertThat(s.remaining()).isZero();
    }
}
