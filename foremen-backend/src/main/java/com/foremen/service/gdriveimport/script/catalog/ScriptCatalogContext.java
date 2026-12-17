package com.foremen.service.gdriveimport.script.catalog;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;

import com.foremen.service.gdriveimport.section.JobCancelledException;
import com.foremen.service.gdriveimport.section.ParseCache;

/**
 * FOR-05-04c (design B3 step 1) - the project, job and parse cache of the section task that is running on
 * this thread. {@code SheetParseOrchestrator.script} is called with just {@code (group, workbook)}, so
 * {@code SectionTask} publishes this holder before it runs a section; reference groups are parsed
 * synchronously on the same thread, so they see the same values. Outside a section task the holder is
 * empty and the runner works without a project (no "last successful version") and without references.
 *
 * <p>The runner also reports, per group, which script version produced the parse (design B7); the
 * section task and its context read it back for the report.</p>
 */
public final class ScriptCatalogContext {

    /**
     * Which version produced the parse of a group (Requirement 8). {@code versionId} is {@code null} when no
     * version passed; the {@code generated*} fields are {@code null} when nothing was generated;
     * {@code generationOutcome} is {@code ACTIVATED} or {@code FAILED}.
     */
    public record VersionUsage(Long versionId, Integer versionNo, Integer attemptsTried, Long generatedVersionId,
            Integer generatedVersionNo, String generationOutcome) {
    }

    /** What the running section task publishes. */
    public record Scope(Long projectId, Long jobId, ParseCache parseCache, Map<String, VersionUsage> usages,
            BooleanSupplier cancelled) {

        public Scope(Long projectId, Long jobId, ParseCache parseCache) {
            this(projectId, jobId, parseCache, new ConcurrentHashMap<>(), () -> false);
        }

        public Scope(Long projectId, Long jobId, ParseCache parseCache, BooleanSupplier cancelled) {
            this(projectId, jobId, parseCache, new ConcurrentHashMap<>(), cancelled);
        }
    }

    private static final ThreadLocal<Scope> CURRENT = new ThreadLocal<>();

    private ScriptCatalogContext() {
    }

    /** The scope of this thread, or {@code null}. */
    public static Scope current() {
        return CURRENT.get();
    }

    /** Records the version usage of a group in the scope of this thread; no-op outside a section task. */
    public static void recordUsage(String groupCode, VersionUsage usage) {
        Scope scope = CURRENT.get();
        if (scope != null && groupCode != null && usage != null) {
            scope.usages().put(groupCode, usage);
        }
    }

    /** The usage recorded for the group on this thread, or {@code null}. */
    public static VersionUsage usageOf(String groupCode) {
        Scope scope = CURRENT.get();
        return scope == null || groupCode == null ? null : scope.usages().get(groupCode);
    }

    /** Publishes the scope; the returned handle restores the previous one on {@link Handle#close()}. */
    public static Handle open(Long projectId, Long jobId, ParseCache parseCache) {
        Scope previous = CURRENT.get();
        CURRENT.set(new Scope(projectId, jobId, parseCache));
        return new Handle(previous);
    }

    /** Like {@link #open(Long, Long, ParseCache)} with the (cheap, throttled) cancel flag of the job. */
    public static Handle open(Long projectId, Long jobId, ParseCache parseCache, BooleanSupplier cancelled) {
        Scope previous = CURRENT.get();
        CURRENT.set(new Scope(projectId, jobId, parseCache, cancelled));
        return new Handle(previous);
    }

    /**
     * FOR-05-04d: throws {@link JobCancelledException} when the job of the running section task is cancelled;
     * no-op outside a section task.
     */
    public static void throwIfCancelled() {
        Scope scope = CURRENT.get();
        if (scope != null && scope.cancelled() != null && scope.cancelled().getAsBoolean()) {
            throw new JobCancelledException();
        }
    }

    /** Restores the previous scope. */
    public static final class Handle implements AutoCloseable {
        private final Scope previous;

        private Handle(Scope previous) {
            this.previous = previous;
        }

        @Override
        public void close() {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }
}
