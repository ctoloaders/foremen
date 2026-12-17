package com.foremen.service.gdriveimport.section;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.foremen.dao.model.GdriveImportSectionStage;
import com.foremen.dao.model.GdriveImportSectionStatus;
import com.foremen.service.gdriveimport.GdriveImportLockGuard;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.ImportContext;

/** FOR-05-04b task 4.1a - the section task (Requirements 21.1-21.3, 21.6, 21.7). */
class SectionTaskTest {

    private static final GdriveImportSectionCode CODE = GdriveImportSectionCode.ROOMS;

    /** Writer with pluggable behaviour. */
    static final class TestWriter implements SectionWriter<Integer> {
        final int total;
        final BiFunction<SectionContext, Integer, UnitOutcome> unit;
        Function<SectionContext, Integer> parse;
        List<Checkpoint> checkpoints = List.of();

        TestWriter(int total, BiFunction<SectionContext, Integer, UnitOutcome> unit) {
            this.total = total;
            this.unit = unit;
            this.parse = ctx -> total;
        }

        @Override
        public GdriveImportSectionCode code() {
            return CODE;
        }

        @Override
        public Integer parse(SectionContext context) {
            return parse.apply(context);
        }

        @Override
        public int total(Integer parsed) {
            return parsed;
        }

        @Override
        public UnitOutcome writeUnit(SectionContext context, Integer parsed, int index) {
            return unit.apply(context, index);
        }

        @Override
        public List<Checkpoint> checkpoints(SectionContext context, Integer parsed) {
            return checkpoints;
        }
    }

    private final InMemorySectionStore store = new InMemorySectionStore(CODE);
    private final List<String> scopeEvents = new ArrayList<>();
    private final AtomicInteger ended = new AtomicInteger();

    private SectionTask task(SectionWriter<?> writer) {
        Authentication auth = new UsernamePasswordAuthenticationToken("42", null,
                List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
        Function<ImportContext, GdriveImportLockGuard.Scope> scope = c -> {
            scopeEvents.add("open:" + c.jobId() + ":" + c.projectId());
            return () -> scopeEvents.add("close");
        };
        return new SectionTask(store, writer, store.job, Path.of("wb.xlsx"), new ParseCache(g -> null), auth,
                scope, 20, ended::incrementAndGet);
    }

    @Test
    void completesAllUnitsAndSetsTotalBeforeTheFirstWrite() {
        List<Integer> totalSeenByUnit = new ArrayList<>();
        List<GdriveImportSectionStage> stageSeenByUnit = new ArrayList<>();
        TestWriter w = new TestWriter(45, (ctx, i) -> {
            totalSeenByUnit.add(store.row(CODE).flushes.get(0).total());
            stageSeenByUnit.add(store.row(CODE).stage);
            return UnitOutcome.SUCCEEDED;
        });

        task(w).run();

        InMemorySectionStore.Row row = store.row(CODE);
        assertThat(row.status).isEqualTo(GdriveImportSectionStatus.COMPLETED);
        assertThat(row.stage).isEqualTo(GdriveImportSectionStage.COMPLETED);
        assertThat(totalSeenByUnit).hasSize(45).containsOnly(45);
        assertThat(stageSeenByUnit).containsOnly(GdriveImportSectionStage.WRITING);
        // flushes: total, 20, 40, final
        assertThat(row.flushes).extracting(SectionProgress.Snapshot::done).contains(0, 20, 40, 45);
        SectionProgress.Snapshot last = row.flushes.get(row.flushes.size() - 1);
        assertThat(last.done()).isEqualTo(last.total());
        assertThat(last.remaining()).isZero();
        assertThat(ended.get()).isEqualTo(1);
    }

    @Test
    void aUnitFailureDoesNotStopTheSection() {
        TestWriter w = new TestWriter(10, (ctx, i) -> {
            if (i == 3) {
                throw new IllegalStateException("bad row");
            }
            return i == 5 ? UnitOutcome.WARNED : i == 6 ? UnitOutcome.SKIPPED : UnitOutcome.SUCCEEDED;
        });

        task(w).run();

        InMemorySectionStore.Row row = store.row(CODE);
        SectionProgress.Snapshot last = row.flushes.get(row.flushes.size() - 1);
        assertThat(last.done()).isEqualTo(10);
        assertThat(last.failed()).isEqualTo(1);
        assertThat(last.warned()).isEqualTo(1);
        assertThat(last.skipped()).isEqualTo(1);
        assertThat(last.succeeded()).isEqualTo(7);
        assertThat(row.status).isEqualTo(GdriveImportSectionStatus.COMPLETED_WITH_WARNINGS);
    }

    @Test
    void sectionFailsWhenEveryUnitFails() {
        task(new TestWriter(3, (ctx, i) -> {
            throw new IllegalStateException("x");
        })).run();

        assertThat(store.row(CODE).status).isEqualTo(GdriveImportSectionStatus.FAILED);
        assertThat(store.row(CODE).failureCode).isEqualTo(SectionTask.ALL_UNITS_FAILED);
    }

    @Test
    void cancelStopsBetweenUnits() {
        AtomicInteger written = new AtomicInteger();
        TestWriter w = new TestWriter(100, (ctx, i) -> {
            if (written.incrementAndGet() == 3) {
                store.cancel.set(true);
            }
            return UnitOutcome.SUCCEEDED;
        });

        task(w).run();

        InMemorySectionStore.Row row = store.row(CODE);
        assertThat(written.get()).isEqualTo(3);
        assertThat(row.status).isEqualTo(GdriveImportSectionStatus.CANCELLED);
        assertThat(row.stage).isEqualTo(GdriveImportSectionStage.CANCELLED);
        assertThat(row.flushes.get(row.flushes.size() - 1).done()).isEqualTo(3);
        assertThat(ended.get()).isEqualTo(1);
    }

    /** FOR-05-04d: a parse loop that stops with JobCancelledException ends the section as CANCELLED, not FAILED. */
    @Test
    void jobCancelledExceptionFromParseEndsSectionCancelled() {
        AtomicInteger written = new AtomicInteger();
        TestWriter w = new TestWriter(5, (ctx, i) -> {
            written.incrementAndGet();
            return UnitOutcome.SUCCEEDED;
        });
        w.parse = ctx -> {
            throw new JobCancelledException();
        };
        task(w).run();
        InMemorySectionStore.Row row = store.row(CODE);
        assertThat(written.get()).isZero();
        assertThat(row.status).isEqualTo(GdriveImportSectionStatus.CANCELLED);
        assertThat(row.failureCode).isNull();
        assertThat(ended.get()).isEqualTo(1);
    }

    /** FOR-05-04d: the scope the task publishes carries the job's cancel flag for the script runner and the AI. */
    @Test
    void taskScopeExposesTheJobCancelFlagToParseLoops() {
        TestWriter w = new TestWriter(1, (ctx, i) -> UnitOutcome.SUCCEEDED);
        w.parse = ctx -> {
            store.cancel.set(true);
            com.foremen.service.gdriveimport.script.catalog.ScriptCatalogContext.throwIfCancelled();
            return 1;
        };
        task(w).run();
        assertThat(store.row(CODE).status).isEqualTo(GdriveImportSectionStatus.CANCELLED);
    }

    @Test
    void cancelDuringParseWritesNothing() {
        AtomicInteger written = new AtomicInteger();
        TestWriter w = new TestWriter(5, (ctx, i) -> {
            written.incrementAndGet();
            return UnitOutcome.SUCCEEDED;
        });
        w.parse = ctx -> {
            store.cancel.set(true);
            return 5;
        };

        task(w).run();

        assertThat(written.get()).isZero();
        assertThat(store.row(CODE).status).isEqualTo(GdriveImportSectionStatus.CANCELLED);
    }

    @Test
    void parseFailureFailsTheSectionWithTheWriterCode() {
        TestWriter w = new TestWriter(5, (ctx, i) -> UnitOutcome.SUCCEEDED);
        w.parse = ctx -> {
            throw new SectionFailedException("error.gdriveImport.parseFailed");
        };

        task(w).run();

        assertThat(store.row(CODE).status).isEqualTo(GdriveImportSectionStatus.FAILED);
        assertThat(store.row(CODE).failureCode).isEqualTo("error.gdriveImport.parseFailed");
    }

    @Test
    void runsAsTheJobUserInsideTheImportScopeAndRestoresTheContext() {
        List<String> seen = new ArrayList<>();
        TestWriter w = new TestWriter(1, (ctx, i) -> {
            Authentication a = SecurityContextHolder.getContext().getAuthentication();
            seen.add(a.getName() + ":" + a.getAuthorities().iterator().next().getAuthority());
            seen.add(String.join(",", scopeEvents));
            return UnitOutcome.SUCCEEDED;
        });
        SecurityContextHolder.clearContext();

        task(w).run();

        assertThat(seen).containsExactly("42:ROLE_ADMIN", "open:7:70");
        assertThat(scopeEvents).containsExactly("open:7:70", "close");
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void checkpointsAndParseMethodAreStoredInTheReport() {
        TestWriter w = new TestWriter(1, (ctx, i) -> UnitOutcome.SUCCEEDED);
        w.parse = ctx -> {
            ctx.parseMethod("SCRIPT");
            return 1;
        };
        w.checkpoints = List.of(new SectionWriter.Checkpoint("roomsCount", "PASSED", 1, 1, java.util.Map.of()));

        task(w).run();

        InMemorySectionStore.Row row = store.row(CODE);
        assertThat(row.parseMethod).isEqualTo("SCRIPT");
        assertThat(row.report.checkpoints()).hasSize(1);
        assertThat(row.report.checkpoints().get(0)).containsEntry("code", "roomsCount")
                .containsEntry("section", "ROOMS");
    }

    @Test
    void doesNothingWhenTheSectionWasAlreadyEnded() {
        store.skip(7L, CODE.name(), "jobEnded");
        AtomicInteger written = new AtomicInteger();

        task(new TestWriter(3, (ctx, i) -> {
            written.incrementAndGet();
            return UnitOutcome.SUCCEEDED;
        })).run();

        assertThat(written.get()).isZero();
        assertThat(store.row(CODE).status).isEqualTo(GdriveImportSectionStatus.SKIPPED);
        assertThat(ended.get()).isEqualTo(1);
    }
}
