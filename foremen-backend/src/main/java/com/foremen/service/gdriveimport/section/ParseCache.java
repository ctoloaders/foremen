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
    private final Map<ParseGroup, Slot> slots = new EnumMap<>(ParseGroup.class);

    public ParseCache(Function<ParseGroup, ParseResult> loader) {
        this(wrap(loader), true);
    }

    private ParseCache(Function<ParseGroup, ParseOutcome> loader, boolean internal) {
        this.loader = loader;
        for (ParseGroup g : ParseGroup.values()) {
            slots.put(g, new Slot());
        }
    }

    /** A cache whose loader returns the full outcome of a group. */
    public static ParseCache ofOutcomes(Function<ParseGroup, ParseOutcome> loader) {
        return new ParseCache(loader, true);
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
                } catch (RuntimeException e) {
                    slot.failure = e;
                    throw e;
                }
            }
            return slot.outcome;
        }
    }

    private static final class Slot {
        private ParseOutcome outcome;
        private boolean loaded;
        private RuntimeException failure;
    }
}
