package com.foremen.service.gdriveimport.section;

import java.util.EnumMap;
import java.util.Map;
import java.util.function.Function;

import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseOutcome;
import com.foremen.service.gdriveimport.parse.ParseResult;

/**
 * FOR-05-04b (design B2) - the parsed groups of one job. A group is parsed once (one script run) even
 * when several section tasks ask for it at the same time: each group has its own lock, so different
 * groups parse in parallel while the same group runs once. A failure is cached too.
 *
 * <p>The loader is either a plain result loader or, in production, the
 * {@code SheetParseOrchestrator} ({@link #ofOutcomes}), which also records the parse method and the
 * validator results of the group ({@link #outcome}).
 */
public class ParseCache {

    private final Function<ParseGroup, ParseOutcome> loader;
    private final Function<ParseGroup, ParseOutcome> detectionLoader;
    private final Map<ParseGroup, Slot> slots = new EnumMap<>(ParseGroup.class);

    public ParseCache(Function<ParseGroup, ParseResult> loader) {
        this(wrap(loader), true);
    }

    private ParseCache(Function<ParseGroup, ParseOutcome> loader, boolean internal) {
        this(loader, (Function<ParseGroup, ParseOutcome>) null);
    }
    private ParseCache(Function<ParseGroup, ParseOutcome> loader, Function<ParseGroup, ParseOutcome> detectionLoader) {
        this.loader = loader;
        this.detectionLoader = detectionLoader;
        for (ParseGroup g : ParseGroup.values()) {
            slots.put(g, new Slot());
        }
    }

    /** A cache whose loader returns the full outcome of a group. */
    public static ParseCache ofOutcomes(Function<ParseGroup, ParseOutcome> loader) {
        return new ParseCache(loader, true);
    }

    /**
     * FOR-05-04d: a cache with a second, detection-only loader (catalogue scripts only, no AI) used by
     * {@link #detect}.
     */
    public static ParseCache ofOutcomes(Function<ParseGroup, ParseOutcome> loader,
                                        Function<ParseGroup, ParseOutcome> detectionLoader) {
        return new ParseCache(loader, detectionLoader);
    }
    private static Function<ParseGroup, ParseOutcome> wrap(Function<ParseGroup, ParseResult> loader) {
        return g -> {
            ParseResult r = loader.apply(g);
            return r == null ? null : ParseOutcome.unchecked(r);
        };
    }

    public ParseResult get(ParseGroup group) {
        ParseOutcome outcome = outcome(group);
        return outcome == null ? null : outcome.result();
    }

    /** The accepted outcome of the group; throws the cached failure when the group was not accepted. */
    public ParseOutcome outcome(ParseGroup group) {
        Slot slot = slots.get(group);
        synchronized (slot) {
            if (slot.failure != null) {
                throw slot.failure;
            }
            if (!slot.loaded) {
                try {
                    slot.outcome = loader.apply(group);
                    slot.loaded = true;
                } catch (JobCancelledException e) {
                    throw e; // FOR-05-04d: a cancel is not a group failure and is not cached
                } catch (RuntimeException e) {
                    slot.failure = e;
                    throw e;
                }
            }
            return slot.outcome;
        }
    }

    /**
     * FOR-05-04d: the outcome of a group for status detection. Uses the job's cached outcome when the group was
     * already parsed (or throws its cached failure); otherwise runs the detection-only loader, which never
     * generates scripts or calls the AI. A detection failure is not cached, so the full parse path of a writing
     * section is unaffected. A detection success is kept apart from the full-path slot. Without a detection
     * loader this is the same as {@link #outcome}.
     */
    public ParseOutcome detect(ParseGroup group) {
        if (detectionLoader == null) {
            return outcome(group);
        }
        Slot slot = slots.get(group);
        synchronized (slot) {
            if (slot.failure != null) {
                throw slot.failure;
            }
            if (slot.loaded) {
                return slot.outcome;
            }
            if (slot.detected == null) {
                slot.detected = detectionLoader.apply(group);
            }
            return slot.detected;
        }
    }
    private static final class Slot {
        private ParseOutcome detected;
        private ParseOutcome outcome;
        private boolean loaded;
        private RuntimeException failure;
    }
}
