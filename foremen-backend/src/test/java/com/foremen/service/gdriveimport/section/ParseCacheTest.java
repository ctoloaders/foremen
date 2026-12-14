package com.foremen.service.gdriveimport.section;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseResult;

/** FOR-05-04b task 4.1a - one script run per group per job. */
class ParseCacheTest {

    @Test
    void concurrentRequestsForOneGroupRunTheLoaderOnce() throws Exception {
        AtomicInteger runs = new AtomicInteger();
        ParseCache cache = new ParseCache(g -> {
            runs.incrementAndGet();
            sleep(50);
            return new ParseResult(g, 1, true, null, List.of());
        });
        ExecutorService pool = Executors.newFixedThreadPool(6);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<ParseResult>> results = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            results.add(pool.submit(() -> {
                go.await();
                return cache.get(ParseGroup.SUMA);
            }));
        }
        go.countDown();
        ParseResult first = results.get(0).get(5, TimeUnit.SECONDS);
        for (Future<ParseResult> f : results) {
            assertThat(f.get(5, TimeUnit.SECONDS)).isSameAs(first);
        }
        pool.shutdown();
        assertThat(runs.get()).isEqualTo(1);
    }

    @Test
    void differentGroupsRunOncePerGroup() {
        Map<ParseGroup, AtomicInteger> runs = new EnumMap<>(ParseGroup.class);
        for (ParseGroup g : ParseGroup.values()) {
            runs.put(g, new AtomicInteger());
        }
        ParseCache cache = new ParseCache(g -> {
            runs.get(g).incrementAndGet();
            return new ParseResult(g, 1, true, null, List.of());
        });
        cache.get(ParseGroup.WYMIARY);
        cache.get(ParseGroup.OFERTA);
        cache.get(ParseGroup.WYMIARY);
        assertThat(runs.get(ParseGroup.WYMIARY).get()).isEqualTo(1);
        assertThat(runs.get(ParseGroup.OFERTA).get()).isEqualTo(1);
        assertThat(runs.get(ParseGroup.SUMA).get()).isZero();
    }

    @Test
    void aFailureIsCachedAndNotRetried() {
        AtomicInteger runs = new AtomicInteger();
        ParseCache cache = new ParseCache(g -> {
            runs.incrementAndGet();
            throw new IllegalStateException("script failed");
        });
        assertThatThrownBy(() -> cache.get(ParseGroup.DOSTAW)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> cache.get(ParseGroup.DOSTAW)).isInstanceOf(IllegalStateException.class);
        assertThat(runs.get()).isEqualTo(1);
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
