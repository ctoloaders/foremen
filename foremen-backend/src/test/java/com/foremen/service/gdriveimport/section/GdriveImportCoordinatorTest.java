package com.foremen.service.gdriveimport.section;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.foremen.dao.model.GdriveImportSectionStatus;
import com.foremen.service.gdriveimport.DriveClient;
import com.foremen.service.gdriveimport.GdriveImportJobTerminator;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.GdriveImportTempFiles;

/** FOR-05-04b task 4.1a - the coordinator (Requirements 3.7, 21.1, 21.2, 21.8; design B2). */
class GdriveImportCoordinatorTest {

    @TempDir
    Path tmp;

    private final InMemorySectionStore store = new InMemorySectionStore();
    private final DriveClient drive = mock(DriveClient.class);
    private final List<String> events = Collections.synchronizedList(new ArrayList<>());
    private final CountDownLatch finished = new CountDownLatch(1);
    private final AtomicInteger active = new AtomicInteger();
    private final AtomicInteger maxActive = new AtomicInteger();
    private ExecutorService sections;

    /** Terminator that only reports when all sections are terminal. */
    private final GdriveImportJobTerminator terminator = new GdriveImportJobTerminator(null, null, null, null) {
        @Override
        public int finish(Long jobId) {
            if (store.allTerminal()) {
                finished.countDown();
                return 1;
            }
            return 0;
        }

        @Override
        public int fail(Long jobId, String reason) {
            events.add("jobFailed:" + reason);
            finished.countDown();
            return 1;
        }
    };

    @AfterEach
    void tearDown() {
        if (sections != null) {
            sections.shutdownNow();
        }
    }

    private SectionWriter<Integer> writer(GdriveImportSectionCode code, int delayMillis, boolean failParse) {
        return new SectionWriter<>() {
            @Override
            public GdriveImportSectionCode code() {
                return code;
            }

            @Override
            public Integer parse(SectionContext ctx) {
                for (GdriveImportSectionCode dep : code.dependsOn()) {
                    GdriveImportSectionStatus s = store.row(dep).status;
                    if (s != GdriveImportSectionStatus.COMPLETED
                            && s != GdriveImportSectionStatus.COMPLETED_WITH_WARNINGS) {
                        events.add("VIOLATION:" + code + " started while " + dep + " is " + s);
                    }
                }
                events.add("start:" + code);
                if (failParse) {
                    throw new SectionFailedException("error.test.boom");
                }
                return 1;
            }

            @Override
            public int total(Integer parsed) {
                return parsed;
            }

            @Override
            public UnitOutcome writeUnit(SectionContext ctx, Integer parsed, int index) {
                int now = active.incrementAndGet();
                maxActive.accumulateAndGet(now, Math::max);
                try {
                    Thread.sleep(delayMillis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                active.decrementAndGet();
                events.add("end:" + code);
                return UnitOutcome.SUCCEEDED;
            }
        };
    }

    private GdriveImportCoordinator coordinator(int pool, List<SectionWriter<?>> writers) {
        sections = Executors.newFixedThreadPool(pool);
        GdriveImportTempFiles tempFiles = mock(GdriveImportTempFiles.class);
        org.mockito.Mockito.when(tempFiles.dir(any())).thenReturn(tmp);
        org.mockito.Mockito.doAnswer(inv -> {
            events.add("download");
            return null;
        }).when(drive).fetchWorkbook(any(), any());
        return new GdriveImportCoordinator(store, drive, tempFiles, terminator, Runnable::run, sections,
                c -> () -> { }, wb -> new ParseCache(g -> null), 20, writers);
    }

    private List<SectionWriter<?>> allWriters(int delay, GdriveImportSectionCode failing) {
        List<SectionWriter<?>> list = new ArrayList<>();
        for (GdriveImportSectionCode c : GdriveImportSectionCode.values()) {
            list.add(writer(c, delay, c == failing));
        }
        return list;
    }

    private void await() throws InterruptedException {
        assertThat(finished.await(20, TimeUnit.SECONDS)).as("job finished").isTrue();
    }

    @Test
    void downloadsOnceAndRunsSectionsInDependencyOrderWithinTheParallelismLimit() throws Exception {
        GdriveImportCoordinator c = coordinator(2, allWriters(40, null));

        c.dispatch(7L);
        await();

        verify(drive, times(1)).fetchWorkbook(any(), any());
        assertThat(events.get(0)).isEqualTo("download");
        assertThat(events).noneMatch(e -> e.startsWith("VIOLATION"));
        for (GdriveImportSectionCode code : GdriveImportSectionCode.values()) {
            assertThat(store.row(code).status).as(code.name()).isEqualTo(GdriveImportSectionStatus.COMPLETED);
            for (GdriveImportSectionCode dep : code.dependsOn()) {
                assertThat(events.indexOf("end:" + dep)).as(dep + " before " + code)
                        .isLessThan(events.indexOf("start:" + code));
            }
        }
        // PROJECT first; TEAM, MATERIALS, DELIVERIES and ROOMS become ready together, pool of 2 caps them
        assertThat(events.indexOf("start:PROJECT")).isLessThan(events.indexOf("start:ROOMS"));
        assertThat(maxActive.get()).isEqualTo(2);
    }

    @Test
    void independentSectionsRunInParallelWhenThePoolAllows() throws Exception {
        GdriveImportCoordinator c = coordinator(4, allWriters(60, null));

        c.dispatch(7L);
        await();

        assertThat(maxActive.get()).isGreaterThan(2).isLessThanOrEqualTo(4);
    }

    @Test
    void failedDependencySkipsDependentsWhileIndependentSectionsContinue() throws Exception {
        GdriveImportCoordinator c = coordinator(4, allWriters(10, GdriveImportSectionCode.ROOMS));

        c.dispatch(7L);
        await();

        assertThat(store.row(GdriveImportSectionCode.ROOMS).status).isEqualTo(GdriveImportSectionStatus.FAILED);
        assertThat(store.row(GdriveImportSectionCode.ROOMS).failureCode).isEqualTo("error.test.boom");
        Map<GdriveImportSectionCode, String> expected = new EnumMap<>(GdriveImportSectionCode.class);
        expected.put(GdriveImportSectionCode.ESTIMATE, "dependencyFailed:ROOMS");
        expected.put(GdriveImportSectionCode.OFFER, "dependencyFailed:ESTIMATE");
        expected.put(GdriveImportSectionCode.ANNEXES, "dependencyFailed:OFFER");
        expected.put(GdriveImportSectionCode.PAYMENTS, "dependencyFailed:OFFER");
        expected.put(GdriveImportSectionCode.SCHEDULE, "dependencyFailed:ESTIMATE");
        expected.put(GdriveImportSectionCode.WORK_REPORTS, "dependencyFailed:SCHEDULE");
        expected.forEach((code, failure) -> {
            assertThat(store.row(code).status).as(code.name()).isEqualTo(GdriveImportSectionStatus.SKIPPED);
            assertThat(store.row(code).failureCode).as(code.name()).isEqualTo(failure);
        });
        for (GdriveImportSectionCode independent : List.of(GdriveImportSectionCode.PROJECT,
                GdriveImportSectionCode.TEAM, GdriveImportSectionCode.MATERIALS,
                GdriveImportSectionCode.DELIVERIES)) {
            assertThat(store.row(independent).status).as(independent.name())
                    .isEqualTo(GdriveImportSectionStatus.COMPLETED);
        }
        assertThat(events).doesNotContain("start:ESTIMATE", "start:SCHEDULE");
    }

    @Test
    void sectionWithoutWriterFailsAndItsDependentsAreSkipped() throws Exception {
        List<SectionWriter<?>> writers = new ArrayList<>(allWriters(0, null));
        writers.removeIf(w -> w.code() == GdriveImportSectionCode.TEAM);
        GdriveImportCoordinator c = coordinator(2, writers);

        c.dispatch(7L);
        await();

        assertThat(store.row(GdriveImportSectionCode.TEAM).status).isEqualTo(GdriveImportSectionStatus.FAILED);
        assertThat(store.row(GdriveImportSectionCode.TEAM).failureCode)
                .isEqualTo(GdriveImportCoordinator.NO_WRITER);
        assertThat(store.row(GdriveImportSectionCode.SCHEDULE).failureCode).isEqualTo("dependencyFailed:TEAM");
        assertThat(store.row(GdriveImportSectionCode.ROOMS).status).isEqualTo(GdriveImportSectionStatus.COMPLETED);
    }

    @Test
    void cancelledJobSkipsSectionsThatBecomeReadyAndEndsRunningOnes() throws Exception {
        List<SectionWriter<?>> writers = allWriters(10, null);
        // cancel while PROJECT writes its unit
        writers.replaceAll(w -> w.code() != GdriveImportSectionCode.PROJECT ? w : new SectionWriter<Integer>() {
            @Override
            public GdriveImportSectionCode code() {
                return GdriveImportSectionCode.PROJECT;
            }

            @Override
            public Integer parse(SectionContext ctx) {
                return 3;
            }

            @Override
            public int total(Integer parsed) {
                return parsed;
            }

            @Override
            public UnitOutcome writeUnit(SectionContext ctx, Integer parsed, int index) {
                if (index == 1) {
                    store.cancel.set(true);
                }
                return UnitOutcome.SUCCEEDED;
            }
        });
        GdriveImportCoordinator c = coordinator(2, writers);

        c.dispatch(7L);
        await();

        assertThat(store.row(GdriveImportSectionCode.PROJECT).status).isEqualTo(GdriveImportSectionStatus.CANCELLED);
        for (GdriveImportSectionCode code : GdriveImportSectionCode.values()) {
            if (code != GdriveImportSectionCode.PROJECT) {
                assertThat(store.row(code).status).as(code.name()).isEqualTo(GdriveImportSectionStatus.SKIPPED);
            }
        }
    }

    @Test
    void downloadFailureFailsTheJobAndStartsNoSection() throws Exception {
        GdriveImportCoordinator c = coordinator(2, allWriters(0, null));
        org.mockito.Mockito.doThrow(new IllegalStateException("no access")).when(drive)
                .fetchWorkbook(any(), any());

        c.dispatch(7L);
        await();

        assertThat(events).containsExactly("jobFailed:" + GdriveImportCoordinator.DOWNLOAD_FAILED);
        assertThat(store.rows.values()).allMatch(r -> r.status == GdriveImportSectionStatus.WAITING);
    }
}
