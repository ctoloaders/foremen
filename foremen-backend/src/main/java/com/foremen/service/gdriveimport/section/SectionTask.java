package com.foremen.service.gdriveimport.section;

import java.nio.file.Path;
import java.util.List;
import java.util.function.Function;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import com.foremen.dao.model.GdriveImportSectionStage;
import com.foremen.dao.model.GdriveImportSectionStatus;
import com.foremen.service.gdriveimport.GdriveImportLockGuard;
import com.foremen.service.gdriveimport.ImportContext;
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

    private final GdriveImportSectionStore store;
    private final SectionWriter<?> writer;
    private final GdriveImportSectionStore.JobInfo job;
    private final Path workbook;
    private final ParseCache parseCache;
    private final Authentication authentication;
    private final Function<ImportContext, GdriveImportLockGuard.Scope> scopeOpener;
    private final int flushUnits;
    private final Runnable onEnded;

    public SectionTask(GdriveImportSectionStore store, SectionWriter<?> writer,
                       GdriveImportSectionStore.JobInfo job, Path workbook, ParseCache parseCache,
                       Authentication authentication,
                       Function<ImportContext, GdriveImportLockGuard.Scope> scopeOpener, int flushUnits,
                       Runnable onEnded) {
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
        try {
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
            status = outcome.status();
            failureCode = outcome.failureCode();
        } catch (SectionFailedException e) {
            status = GdriveImportSectionStatus.FAILED;
            failureCode = e.failureCode();
        } catch (RuntimeException e) {
            log.warn("Gdrive import {}: section {} failed: {}", jobId, code, e.toString());
            status = GdriveImportSectionStatus.FAILED;
            failureCode = SECTION_ERROR;
        }
        try {
            progress.flush();
        } catch (RuntimeException e) {
            log.warn("Gdrive import {}: section {} final flush failed: {}", jobId, code, e.getMessage());
        }
        store.finish(jobId, code, status, failureCode, ctx.parseMethod(), report.build());
    }

    private record Outcome(GdriveImportSectionStatus status, String failureCode) {
        static Outcome of(GdriveImportSectionStatus status) {
            return new Outcome(status, null);
        }
    }

    private Outcome runSection(SectionWriter<Object> w, SectionContext ctx, SectionProgress progress,
                               ImportReportBuilder report) {
        Long jobId = job.jobId();
        String code = code();
        if (ctx.isCancelled()) {
            return Outcome.of(GdriveImportSectionStatus.CANCELLED);
        }
        Object parsed = w.parse(ctx);
        if (ctx.isCancelled()) {
            return Outcome.of(GdriveImportSectionStatus.CANCELLED);
        }
        int total = Math.max(0, w.total(parsed));
        progress.setTotal(total);
        store.stage(jobId, code, GdriveImportSectionStage.WRITING);
        for (int i = 0; i < total; i++) {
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
        SectionProgress.Snapshot s = progress.snapshot();
        if (total > 0 && s.failed() == total) {
            return new Outcome(GdriveImportSectionStatus.FAILED, ALL_UNITS_FAILED);
        }
        return Outcome.of(s.failed() > 0 || s.warned() > 0
                ? GdriveImportSectionStatus.COMPLETED_WITH_WARNINGS : GdriveImportSectionStatus.COMPLETED);
    }
}
