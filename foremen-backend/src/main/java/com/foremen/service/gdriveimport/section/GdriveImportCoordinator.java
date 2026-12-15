package com.foremen.service.gdriveimport.section;

import java.nio.file.Path;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.stereotype.Component;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.dao.model.GdriveImportMode;
import com.foremen.dao.model.GdriveImportSectionStatus;
import com.foremen.service.gdriveimport.DriveClient;
import com.foremen.service.gdriveimport.GdriveImportDispatcher;
import com.foremen.service.gdriveimport.GdriveImportErrors;
import com.foremen.service.gdriveimport.GdriveImportJobTerminator;
import com.foremen.service.gdriveimport.GdriveImportLockGuard;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.GdriveImportTempFiles;
import com.foremen.service.gdriveimport.ImportContext;
import com.foremen.service.gdriveimport.decision.GdriveImportDecisionService;
import com.foremen.service.gdriveimport.parse.SheetParseOrchestrator;

import lombok.extern.slf4j.Slf4j;

/**
 * FOR-05-04b (Requirements 3.7, 21.1-21.8; design B1, B2) - runs on {@code gdriveImportTaskExecutor}:
 * downloads the workbook once, then submits {@link SectionTask}s to {@code gdriveImportSectionExecutor}
 * by the dependency graph of {@link GdriveImportSectionCode}. After every section ends it re-evaluates the
 * {@code WAITING} sections (all dependencies completed: submit; a dependency failed, skipped or cancelled:
 * {@code SKIPPED} with {@code dependencyFailed:<section>}) and asks the terminator to end the job. The
 * graph state lives in {@code gdrive_import_sections}, not in memory.
 */
@Slf4j
@Component
public class GdriveImportCoordinator implements GdriveImportDispatcher {

    /** Failure code of the job when the workbook cannot be downloaded. */
    public static final String DOWNLOAD_FAILED = "error.gdriveImport.downloadFailed";
    /** Failure code of a section without a registered writer. */
    public static final String NO_WRITER = "error.gdriveImport.sectionNotImplemented";
    public static final String WORKBOOK_FILE = "workbook.xlsx";

    private final GdriveImportSectionStore store;
    private final DriveClient driveClient;
    private final GdriveImportTempFiles tempFiles;
    private final GdriveImportJobTerminator terminator;
    private final Executor taskExecutor;
    private final Executor sectionExecutor;
    private final Function<ImportContext, GdriveImportLockGuard.Scope> scopeOpener;
    private final Function<Path, ParseCache> parserFactory;
    private final Map<GdriveImportSectionCode, SectionWriter<?>> writers =
            new EnumMap<>(GdriveImportSectionCode.class);
    private final int flushUnits;
    /** FOR-05-04c: raises the decisions of paused sections; absent in plain unit wiring. */
    private GdriveImportDecisionService decisions;

    @Autowired
    public GdriveImportCoordinator(GdriveImportSectionStore store, DriveClient driveClient,
                                   GdriveImportTempFiles tempFiles, GdriveImportJobTerminator terminator,
                                   @Qualifier("gdriveImportTaskExecutor") Executor taskExecutor,
                                   @Qualifier("gdriveImportSectionExecutor") Executor sectionExecutor,
                                   GdriveImportLockGuard lockGuard, SheetParseOrchestrator orchestrator,
                                   GdriveImportProperties props,
                                   ObjectProvider<SectionWriter<?>> sectionWriters) {
        this(store, driveClient, tempFiles, terminator, taskExecutor, sectionExecutor, lockGuard::bypass,
                orchestrator::newCache, props.counterFlushUnits(),
                sectionWriters.orderedStream().collect(Collectors.toList()));
    }

    @Autowired(required = false)
    void setDecisions(GdriveImportDecisionService decisions) {
        this.decisions = decisions;
    }

    /** Wiring constructor, also used by tests. */
    public GdriveImportCoordinator(GdriveImportSectionStore store, DriveClient driveClient,
                                   GdriveImportTempFiles tempFiles, GdriveImportJobTerminator terminator,
                                   Executor taskExecutor, Executor sectionExecutor,
                                   Function<ImportContext, GdriveImportLockGuard.Scope> scopeOpener,
                                   Function<Path, ParseCache> parserFactory,
                                   int flushUnits, List<SectionWriter<?>> sectionWriters) {
        this.store = store;
        this.driveClient = driveClient;
        this.tempFiles = tempFiles;
        this.terminator = terminator;
        this.taskExecutor = taskExecutor;
        this.sectionExecutor = sectionExecutor;
        this.scopeOpener = scopeOpener;
        this.parserFactory = parserFactory;
        this.flushUnits = flushUnits;
        for (SectionWriter<?> w : sectionWriters) {
            writers.put(w.code(), w);
        }
    }

    @Override
    public void dispatch(Long jobId) {
        try {
            taskExecutor.execute(() -> run(jobId));
        } catch (RejectedExecutionException e) {
            log.warn("Gdrive import {}: coordinator queue is full", jobId);
            failQuietly(jobId, GdriveImportErrors.INTERRUPTED);
        } catch (RuntimeException e) {
            log.warn("Gdrive import {}: dispatch failed: {}", jobId, e.getMessage());
            failQuietly(jobId, GdriveImportErrors.INTERRUPTED);
        }
    }

    /** Runs the coordinator part of the job; synchronous so tests can call it directly. */
    public void run(Long jobId) {
        try {
            GdriveImportSectionStore.JobInfo job = store.job(jobId);
            if (job == null) {
                return;
            }
            store.markJobRunning(jobId);
            Path workbook = null;
            ParseCache parseCache = null;
            if (job.mode() != GdriveImportMode.DELETE_IMPORTED) { // FOR-05-04c 11.4: deletion needs no file
                workbook = tempFiles.dir(jobId).resolve(WORKBOOK_FILE);
                try {
                    driveClient.fetchWorkbook(job.fileId(), workbook);
                } catch (RuntimeException e) {
                    log.warn("Gdrive import {}: workbook download failed: {}", jobId, e.toString());
                    failQuietly(jobId, DOWNLOAD_FAILED);
                    return;
                }
                parseCache = parserFactory.apply(workbook);
            }
            JobRun run = new JobRun(job, workbook, parseCache, authentication(job));
            advance(run);
        } catch (RuntimeException e) {
            log.error("Gdrive import {}: coordinator failed", jobId, e);
            failQuietly(jobId, GdriveImportErrors.INTERRUPTED);
        }
    }

    /** Re-evaluates the graph and tries to end the job; serialized per job. */
    private void advance(JobRun run) {
        synchronized (run) {
            try {
                schedule(run);
                if (terminator.finish(run.job.jobId()) == 0) {
                    pauseQuietly(run.job.jobId());
                }
            } catch (RuntimeException e) {
                log.error("Gdrive import {}: scheduling failed", run.job.jobId(), e);
                failQuietly(run.job.jobId(), GdriveImportErrors.INTERRUPTED);
            }
        }
    }

    /** FOR-05-04c (Requirement 24.5): best effort, a failed pause check never fails the job. */
    private void pauseQuietly(Long jobId) {
        try {
            terminator.pauseIfAwaitingDecision(jobId);
        } catch (RuntimeException e) {
            log.warn("Gdrive import {}: pause check failed: {}", jobId, e.getMessage());
        }
    }

    private void schedule(JobRun run) {
        Long jobId = run.job.jobId();
        boolean changed = true;
        while (changed) {
            changed = false;
            Map<String, GdriveImportSectionStatus> status = new HashMap<>();
            store.sections(jobId).forEach(s -> status.put(s.code(), s.status()));
            boolean cancelled = store.isCancelRequested(jobId);
            List<String> targets = run.job.targetSections();
            for (GdriveImportSectionCode code : GdriveImportSectionCode.ordered()) {
                if (targets != null && !targets.contains(code.name())) {
                    continue; // FOR-05-04c design C5: only the job's target sections
                }
                if (status.get(code.name()) != GdriveImportSectionStatus.WAITING
                        || run.submitted.contains(code)) {
                    continue;
                }
                String failedDependency = null;
                boolean ready = true;
                for (GdriveImportSectionCode dep : code.dependsOn()) {
                    if (targets != null && !targets.contains(dep.name())) {
                        continue; // not part of this job; upstream presence is checked at start
                    }
                    GdriveImportSectionStatus ds = status.get(dep.name());
                    if (ds == null || !ds.isTerminal()) {
                        ready = false;
                    } else if (ds != GdriveImportSectionStatus.COMPLETED
                            && ds != GdriveImportSectionStatus.COMPLETED_WITH_WARNINGS
                            && failedDependency == null) {
                        failedDependency = dep.name();
                    }
                }
                if (failedDependency != null) {
                    changed |= store.skip(jobId, code.name(), GdriveImportErrors.DEPENDENCY_FAILED + failedDependency);
                } else if (ready && cancelled) {
                    changed |= store.skip(jobId, code.name(), GdriveImportErrors.SKIPPED_JOB_ENDED);
                } else if (ready) {
                    changed |= submit(run, code);
                }
            }
        }
    }

    /** @return {@code true} when the section ended here without a task (no writer, executor full) */
    private boolean submit(JobRun run, GdriveImportSectionCode code) {
        SectionWriter<?> writer = writers.get(code);
        Long jobId = run.job.jobId();
        if (writer == null) {
            return failWithoutTask(jobId, code, NO_WRITER);
        }
        run.submitted.add(code);
        SectionTask task = new SectionTask(store, writer, run.job, run.workbook, run.parseCache,
                run.authentication, scopeOpener, flushUnits, () -> onSectionEnded(run, code), decisions);
        try {
            sectionExecutor.execute(task);
            return false;
        } catch (RejectedExecutionException e) {
            log.warn("Gdrive import {}: section {} rejected by the executor", jobId, code);
            return failWithoutTask(jobId, code, GdriveImportErrors.INTERRUPTED);
        }
    }

    /**
     * A task that ended is no longer in flight. A section it left {@code WAITING} (a decision answered while
     * the task was pausing) must be submittable again; terminal and {@code AWAITING_DECISION} sections are
     * not {@code WAITING}, so forgetting the task changes nothing for them.
     */
    private void onSectionEnded(JobRun run, GdriveImportSectionCode code) {
        synchronized (run) {
            run.submitted.remove(code);
        }
        advance(run);
    }

    private boolean failWithoutTask(Long jobId, GdriveImportSectionCode code, String failureCode) {
        if (store.start(jobId, code.name())) {
            store.finish(jobId, code.name(), GdriveImportSectionStatus.FAILED, failureCode, null, null);
        }
        return true;
    }

    private void failQuietly(Long jobId, String reason) {
        try {
            terminator.fail(jobId, reason);
        } catch (RuntimeException e) {
            log.warn("Gdrive import {}: could not fail the job: {}", jobId, e.getMessage());
        }
    }

    private static Authentication authentication(GdriveImportSectionStore.JobInfo job) {
        List<SimpleGrantedAuthority> authorities = job.roleCode() == null ? List.of()
                : List.of(new SimpleGrantedAuthority("ROLE_" + job.roleCode()));
        return new UsernamePasswordAuthenticationToken(String.valueOf(job.userId()), null, authorities);
    }

    /** In-memory handle of one running job; the graph state itself is in the database. */
    private static final class JobRun {
        final GdriveImportSectionStore.JobInfo job;
        final Path workbook;
        final ParseCache parseCache;
        final Authentication authentication;
        final Set<GdriveImportSectionCode> submitted = new HashSet<>();

        JobRun(GdriveImportSectionStore.JobInfo job, Path workbook, ParseCache parseCache,
               Authentication authentication) {
            this.job = job;
            this.workbook = workbook;
            this.parseCache = parseCache;
            this.authentication = authentication;
        }
    }
}
