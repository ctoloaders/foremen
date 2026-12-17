package com.foremen.service.gdriveimport.section;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

/** FOR-05-04d - the throttled cancel flag reads its source at most once per interval. */
class ThrottledCancelTest {

    @Test
    void readsSourceOncePerIntervalAndLatchesTrue() {
        AtomicLong clock = new AtomicLong();
        AtomicInteger reads = new AtomicInteger();
        java.util.concurrent.atomic.AtomicBoolean flag = new java.util.concurrent.atomic.AtomicBoolean();
        ThrottledCancel t = new ThrottledCancel(() -> {
            reads.incrementAndGet();
            return flag.get();
        }, 1000, clock::get);

        assertThat(t.getAsBoolean()).isFalse();
        assertThat(t.getAsBoolean()).isFalse();
        assertThat(reads.get()).isEqualTo(1);

        flag.set(true);
        assertThat(t.getAsBoolean()).isFalse(); // still inside the interval
        clock.set(1_000_000_000L);
        assertThat(t.getAsBoolean()).isTrue();
        assertThat(t.getAsBoolean()).isTrue();
        assertThat(reads.get()).isEqualTo(2);
    }
}
