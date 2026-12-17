package com.foremen.service.gdriveimport.section;

import java.nio.file.Path;
import java.util.List;
import java.util.function.Function;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import com.foremen.dao.model.GdriveImportMode;
import com.foremen.dao.model.GdriveImportSectionStage;
import com.foremen.dao.model.GdriveImportSectionStatus;
import com.foremen.service.gdriveimport.GdriveImportLockGuard;
import com.foremen.service.gdriveimport.ImportContext;
import com.foremen.dao.model.DecisionEntity;
import com.foremen.dao.model.DecisionStatus;
import com.foremen.service.gdriveimport.decision.DecisionRequiredException;
import com.foremen.service.gdriveimport.decision.GdriveImportDecisionService;
import com.foremen.service.gdriveimport.report.ImportReportBuilder;

import lombok.extern.slf4j.Slf4j;

/**
 * FOR-05-04b (Requirements 21.1-21.3, 21.6, 21.7; design B2) - runs one section: {@code PARSING}, then
 * {@code WRITING} unit by unit, then a terminal status. The job user's authentication is copied into the
 * task thread, the writes run inside the {@link ImportContext} bypass scope, and the cancel flag is read
 * between units. A failing unit is counted and the section goes on.
 */
@Slf4j
public class SectionTask implements Runnable {

    /** Failure code of a section whose every unit failed. */
    public static final String ALL_UNITS_FAILED = "error.gdriveImport.allUnitsFailed";
    /** Failure code of a section that threw outside a unit. */
    public static final String SECTION_ERROR = "error.gdriveImport.sectionFailed";

    /** FOR-05-04d: the parse loops read the job's cancel flag at most this often. */
    private static final long CANCEL_CHECK_MILLIS = 1_000L;
    private final GdriveImportSectionStore store;
    private final SectionWriter<?> writer;
    private final GdriveImportSectionStore.JobInfo job;
    private final Path workbook;
    private final ParseCache parseCache;
    private final Authentication authentication;
    private final Function<ImportContext, GdriveImportLockGuard.Scope> scopeOpener;
    private final int flushUnits;
    private final Runnable onEnded;
    /** FOR-05-04c: raises decisions; {@code null} where unsupported (a decision then fails the section). */
    private final GdriveImportDecisionService decisions;

    public SectionTask(GdriveImportSectionStore store, SectionWriter<?> writer,
                       GdriveImportSectionStore.JobInfo job, Path workbook, ParseCache parseCache,
                       Authentication authentication,
                       Function<ImportContext, GdriveImportLockGuard.Scope> scopeOpener, int flushUnits,
                       Runnable onEnded) {
        this(store, writer, job, workbook, parseCache, authentication, scopeOpener, flushUnits, onEnded, null);
    }

    public SectionTask(GdriveImportSectionStore store, SectionWriter<?> writer,
                       GdriveImportSectionStore.JobInfo job, Path workbook, ParseCache parseCache,
                       Authentication authentication,
                       Function<ImportContext, GdriveImportLockGuard.Scope> scopeOpener, int flushUnits,
                       Runnable onEnded, GdriveImportDecisionService decisions) {
        this.decisions = decisions;
        this.store = store;
        this.writer = writer;
        this.job = job;
        this.workbook = workbook;
        this.parseCache = parseCache;
        this.authentication = authentication;
        this.scopeOpener = scopeOpener;
        this.flushUnits = flushUnits;
        this.onEnded = onEnded;
    }

    @Override
    public void run() {
        SecurityContext previous = SecurityContextHolder.getContext();
        SecurityContext own = SecurityContextHolder.createEmptyContext();
        own.setAuthentication(authentication);
        SecurityContextHolder.setContext(own);
        try (var ignored = com.foremen.service.gdriveimport.script.catalog.ScriptCatalogContext
                .open(job.projectId(), job.jobId(), parseCache,
                        new ThrottledCancel(() -> store.isCancelRequested(job.jobId()), CANCEL_CHECK_MILLIS))) {
            execute();
        } catch (RuntimeException e) {
            log.error("Gdrive import {}: section {} could not be finished", job.jobId(), code(), e);
        } finally {
            SecurityContextHolder.setContext(previous);
            try {
                onEnded.run();
            } catch (RuntimeException e) {
                log.warn("Gdrive import {}: section {} follow-up failed: {}", job.jobId(), code(), e.getMessage());
            }
        }
    }

    private String code() {
        return writer.code().name();
    }

    @SuppressWarnings("unchecked")
    private SectionWriter<Object> typedWriter() {
        return (SectionWriter<Object>) writer;
    }

    private void execute() {
        Long jobId = job.jobId();
        String code = code();
        if (!store.start(jobId, code)) {
            return; // already ended by cancel or the sweep
        }
        SectionProgress progress = new SectionProgress(s -> store.counters(jobId, code, s), flushUnits);
        ImportReportBuilder report = new ImportReportBuilder();
        SectionContext ctx = new SectionContext(jobId, job.projectId(), job.userId(), workbook, parseCache,
                progress, report, () -> store.isCancelRequested(jobId));
        GdriveImportSectionStatus status;
        String failureCode = null;
        try (GdriveImportLockGuard.Scope ignored = scopeOpener.apply(new ImportContext(jobId, job.projectId()))) {
            Outcome outcome = runSection(typedWriter(), ctx, progress, report);
            if (outcome.paused()) {
                flushQuietly(progress);
                return; // awaiting a decision: no finish, the section row is AWAITING_DECISION
            }
            status = outcome.status();
            failureCode = outcome.failureCode();
        } catch (JobCancelledException e) {
            // FOR-05-04d: cancelled inside a parse loop; parsing precedes writing, so nothing is half-written
            status = GdriveImportSectionStatus.CANCELLED;
        } catch (SectionFailedException e) {
            status = GdriveImportSectionStatus.FAILED;
            failureCode = e.failureCode();
        } catch (RuntimeException e) {
            log.warn("Gdrive import {}: section {} failed: {}", jobId, code, e.toString());
            status = GdriveImportSectionStatus.FAILED;
            failureCode = SECTION_ERROR;
        }
        flushQuietly(progress);
        com.foremen.service.gdriveimport.report.ImportReport built = report.build();
        if (built.scriptVersion() != null) {
            try {
                store.scriptVersion(jobId, code, built.scriptVersionId(), built.scriptAttemptsTried(),
                        built.generatedVersionId());
            } catch (RuntimeException e) {
                log.warn("Gdrive import {}: section {} script version not stored: {}", jobId, code, e.getMessage());
            }
        }
        store.finish(jobId, code, status, failureCode, ctx.parseMethod(), built);
    }

    private void flushQuietly(SectionProgress progress) {
        try {
            progress.flush();
        } catch (RuntimeException e) {
            log.warn("Gdrive import {}: section {} final flush failed: {}", job.jobId(), code(), e.getMessage());
        }
    }
    private record Outcome(GdriveImportSectionStatus status, String failureCode) {
        static final Outcome PAUSED = new Outcome(null, null);
        boolean paused() {
            return status == null;
        }
        static Outcome of(GdriveImportSectionStatus status) {
            return new Outcome(status, null);
        }
    }

    /** Upper bound of reruns after an automatically resolved decision (one per decision code). */
    private static final int MAX_DECISION_ROUNDS = 3;

    /**
     * FOR-05-04c (Requirements 24.2, 24.9): a {@link DecisionRequiredException} raises the decision. A pending
     * decision pauses the section (no {@code finish}). A decision resolved at once ({@code decision-auto}) lets the
     * section go on from its start with the resolved decision, and {@code awaitDecision} is not called.
     */
    private Outcome runSection(SectionWriter<Object> w, SectionContext ctx, SectionProgress progress,
                               ImportReportBuilder report) {
        for (int round = 0; round < MAX_DECISION_ROUNDS; round++) {
            try {
                return runSectionOnce(w, ctx, progress, report);
            } catch (DecisionRequiredException e) {
                if (decisions == null) {
                    throw e;
                }
                if (pause(e)) {
                    return Outcome.PAUSED;
                }
            }
        }
        return new Outcome(GdriveImportSectionStatus.FAILED, SECTION_ERROR);
    }

    /** @return {@code true} when the section waits for the user, {@code false} when the decision is resolved */
    private boolean pause(DecisionRequiredException e) {
        Long jobId = job.jobId();
        String code = code();
        DecisionEntity decision = decisions.raise(jobId, e);
        if (decision.getStatus() == DecisionStatus.RESOLVED) {
            return false;
        }
        if (store.awaitDecision(jobId, code)
                && decisions.resolvedFor(jobId, e.request().code()).isPresent()) {
            // Answered between raise and awaitDecision: the answer found no paused section, so undo the pause
            // (section WAITING, job RUNNING even when another section's pause check already paused the job).
            // The coordinator forgets the ended task (see its submit), so its next pass runs the section again.
            store.resumeDecision(jobId, code);
        }
        return true;
    }

    private Outcome runSectionOnce(SectionWriter<Object> w, SectionContext ctx, SectionProgress progress,
                                   ImportReportBuilder report) {
        Long jobId = job.jobId();
        String code = code();
        if (ctx.isCancelled()) {
            return Outcome.of(GdriveImportSectionStatus.CANCELLED);
        }
        if (job.mode() != GdriveImportMode.DELETE_IMPORTED) {
            w.precheck(ctx);
        }
        int deleteTotal = 0;
        if (job.mode().deletesFirst()) {
            store.stage(jobId, code, GdriveImportSectionStage.DELETING);
            DeletePlan plan = w.delete(ctx);
            deleteTotal = Math.max(0, plan.toDelete());
            progress.setTotal(deleteTotal);
            for (int i = 0; i < deleteTotal; i++) {
                if (ctx.isCancelled()) {
                    return Outcome.of(GdriveImportSectionStatus.CANCELLED);
                }
                try {
                    progress.record(plan.deleteUnit().apply(i));
                } catch (RuntimeException e) {
                    log.warn("Gdrive import {}: section {} delete unit {} failed: {}", jobId, code, i, e.toString());
                    progress.recordFailed();
                }
            }
            if (job.mode() == GdriveImportMode.DELETE_IMPORTED) {
                return endOf(progress, deleteTotal);
            }
            if (ctx.isCancelled()) {
                return Outcome.of(GdriveImportSectionStatus.CANCELLED);
            }
            store.stage(jobId, code, GdriveImportSectionStage.PARSING);
        }
        Object parsed = w.parse(ctx);
        if (ctx.isCancelled()) {
            return Outcome.of(GdriveImportSectionStatus.CANCELLED);
        }
        int writeTotal = Math.max(0, w.total(parsed));
        int total = deleteTotal + writeTotal;
        progress.setTotal(total);
        store.stage(jobId, code, GdriveImportSectionStage.WRITING);
        for (int i = 0; i < writeTotal; i++) {
            if (ctx.isCancelled()) {
                return Outcome.of(GdriveImportSectionStatus.CANCELLED);
            }
            try {
                progress.record(w.writeUnit(ctx, parsed, i));
            } catch (RuntimeException e) {
                log.warn("Gdrive import {}: section {} unit {} failed: {}", jobId, code, i, e.toString());
                progress.recordFailed();
            }
        }
        try {
            List<SectionWriter.Checkpoint> checkpoints = w.checkpoints(ctx, parsed);
            for (SectionWriter.Checkpoint c : checkpoints) {
                report.checkpoint(c.code(), code, c.result(), c.passed(), c.total(), c.params());
            }
        } catch (RuntimeException e) {
            log.warn("Gdrive import {}: section {} checkpoints failed: {}", jobId, code, e.toString());
        }
        return endOf(progress, total);
    }

    private static Outcome endOf(SectionProgress progress, int total) {
        SectionProgress.Snapshot s = progress.snapshot();
        if (total > 0 && s.failed() == total) {
            return new Outcome(GdriveImportSectionStatus.FAILED, ALL_UNITS_FAILED);
        }
        return Outcome.of(s.failed() > 0 || s.warned() > 0
                ? GdriveImportSectionStatus.COMPLETED_WITH_WARNINGS : GdriveImportSectionStatus.COMPLETED);
    }
}
