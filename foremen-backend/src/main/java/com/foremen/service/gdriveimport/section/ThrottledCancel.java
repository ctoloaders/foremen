package com.foremen.service.gdriveimport.section;

import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/**
 * FOR-05-04d - a cancel flag read through at most once per interval, for the parse loops whose checks would
 * otherwise each hit the database. Once the flag is seen set it stays set.
 */
public final class ThrottledCancel implements BooleanSupplier {

    private final BooleanSupplier source;
    private final long intervalNanos;
    private final LongSupplier nanoClock;
    private volatile boolean cancelled;
    private volatile long nextReadAt;
    private volatile boolean readOnce;

    public ThrottledCancel(BooleanSupplier source, long intervalMillis) {
        this(source, intervalMillis, System::nanoTime);
    }

    ThrottledCancel(BooleanSupplier source, long intervalMillis, LongSupplier nanoClock) {
        this.source = source;
        this.intervalNanos = intervalMillis * 1_000_000L;
        this.nanoClock = nanoClock;
    }

    @Override
    public boolean getAsBoolean() {
        if (cancelled) {
            return true;
        }
        long now = nanoClock.getAsLong();
        if (readOnce && now - nextReadAt < 0) {
            return false;
        }
        boolean value = source.getAsBoolean();
        readOnce = true;
        nextReadAt = now + intervalNanos;
        if (value) {
            cancelled = true;
        }
        return value;
    }
}
