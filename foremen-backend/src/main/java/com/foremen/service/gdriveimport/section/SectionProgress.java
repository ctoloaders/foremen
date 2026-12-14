package com.foremen.service.gdriveimport.section;

import java.util.function.LongSupplier;

/**
 * FOR-05-04b (Requirements 21.2, 21.4, 21.5) - thread-safe counters of one section. {@code remaining}
 * is {@code total - done}. The counters are handed to the {@link Sink} at most every {@code flushUnits}
 * units or {@code flushIntervalMillis}, when the total is set, and at the end ({@link #flush()}).
 */
public class SectionProgress {

    /** One consistent reading of the counters. */
    public record Snapshot(Integer total, int done, int succeeded, int warned, int skipped, int failed,
                           String secondaryCode, Integer secondaryDone, Integer secondaryTotal) {
        /** Units not yet processed; {@code null} while the total is unknown. */
        public Integer remaining() {
            return total == null ? null : Math.max(0, total - done);
        }
    }

    /** Receives the snapshots (writes {@code gdrive_import_sections}). */
    @FunctionalInterface
    public interface Sink {
        void write(Snapshot snapshot);
    }

    public static final long DEFAULT_FLUSH_INTERVAL_MILLIS = 1000L;

    private final Sink sink;
    private final int flushUnits;
    private final long flushIntervalMillis;
    private final LongSupplier clockMillis;

    private Integer total;
    private int done;
    private int succeeded;
    private int warned;
    private int skipped;
    private int failed;
    private String secondaryCode;
    private Integer secondaryDone;
    private Integer secondaryTotal;
    private int unitsSinceFlush;
    private long lastFlush;

    public SectionProgress(Sink sink, int flushUnits) {
        this(sink, flushUnits, DEFAULT_FLUSH_INTERVAL_MILLIS, System::currentTimeMillis);
    }

    public SectionProgress(Sink sink, int flushUnits, long flushIntervalMillis, LongSupplier clockMillis) {
        this.sink = sink;
        this.flushUnits = Math.max(1, flushUnits);
        this.flushIntervalMillis = flushIntervalMillis;
        this.clockMillis = clockMillis;
        this.lastFlush = clockMillis.getAsLong();
    }

    /** Sets the total (after the parse, before the first write) and publishes it at once. */
    public synchronized void setTotal(int value) {
        this.total = value;
        flushLocked();
    }

    /** Counts one finished unit. */
    public synchronized void record(UnitOutcome outcome) {
        done++;
        switch (outcome) {
            case SUCCEEDED -> succeeded++;
            case WARNED -> warned++;
            case SKIPPED -> skipped++;
        }
        afterUnit();
    }

    /** Counts a unit that failed; the section goes on. */
    public synchronized void recordFailed() {
        done++;
        failed++;
        afterUnit();
    }

    /** Sets the secondary counter (for example files copied of files to copy). */
    public synchronized void secondary(String code, int doneValue, int totalValue) {
        this.secondaryCode = code;
        this.secondaryDone = doneValue;
        this.secondaryTotal = totalValue;
        if (clockMillis.getAsLong() - lastFlush >= flushIntervalMillis) {
            flushLocked();
        }
    }

    /** Writes the current counters now. */
    public synchronized void flush() {
        flushLocked();
    }

    public synchronized Snapshot snapshot() {
        return new Snapshot(total, done, succeeded, warned, skipped, failed, secondaryCode, secondaryDone,
                secondaryTotal);
    }

    private void afterUnit() {
        unitsSinceFlush++;
        if (unitsSinceFlush >= flushUnits || clockMillis.getAsLong() - lastFlush >= flushIntervalMillis) {
            flushLocked();
        }
    }

    private void flushLocked() {
        unitsSinceFlush = 0;
        lastFlush = clockMillis.getAsLong();
        sink.write(snapshot());
    }
}
