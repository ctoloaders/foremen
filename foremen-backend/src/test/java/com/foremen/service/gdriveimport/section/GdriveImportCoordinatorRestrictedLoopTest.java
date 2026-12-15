package com.foremen.service.gdriveimport.section;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.foremen.dao.model.GdriveImportMode;
import com.foremen.dao.model.GdriveImportSectionStatus;
import com.foremen.service.gdriveimport.DriveClient;
import com.foremen.service.gdriveimport.GdriveImportJobTerminator;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.GdriveImportTempFiles;

/**
 * FOR-05-04c task 8.3 - the coordinator loop restricted by {@code target_sections} and the
 * {@code DELETE_IMPORTED} mode that never touches Drive (Requirements 10.3, 11.4; design C5).
 */
class GdriveImportCoordinatorRestrictedLoopTest {

    @TempDir
    Path tmp;

    private final DriveClient drive = mock(DriveClient.class);
    private final List<String> events = Collections.synchronizedList(new ArrayList<>());
    private final CountDownLatch finished = new CountDownLatch(1);
    private ExecutorService sections;

    /** Store whose job carries the mode and target sections under test; rows exist for the targets only. */
    private InMemorySectionStore store(GdriveImportMode mode, List<String> targets, GdriveImportSectionCode... rows) {
        return new InMemorySectionStore(rows) {
            @Override
            public JobInfo job(Long jobId) {
                return new JobInfo(7L, 70L, 42L, "ADMIN", "file-1", false, mode, targets);
            }
        };
    }

    @AfterEach
    void tearDown() {
        if (sections != null) {
            sections.shutdownNow();
        }
    }

    private SectionWriter<Integer> writer(GdriveImportSectionCode code) {
        return new SectionWriter<>() {
            @Override
            public GdriveImportSectionCode code() {
                return code;
            }

            @Override
            public DeletePlan delete(SectionContext ctx) {
                events.add("delete:" + code);
                return DeletePlan.empty();
            }

            @Override
            public Integer parse(SectionContext ctx) {
                events.add("parse:" + code);
                return 1;
            }

            @Override
            public int total(Integer parsed) {
                return parsed;
            }

            @Override
            public UnitOutcome writeUnit(SectionContext ctx, Integer parsed, int index) {
                events.add("write:" + code);
                return UnitOutcome.SUCCEEDED;
            }
        };
    }

    private GdriveImportCoordinator coordinator(InMemorySectionStore store) {
        sections = Executors.newFixedThreadPool(4);
        GdriveImportTempFiles tempFiles = mock(GdriveImportTempFiles.class);
        when(tempFiles.dir(any())).thenReturn(tmp);
        GdriveImportJobTerminator terminator = new GdriveImportJobTerminator(null, null, null, null) {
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
        List<SectionWriter<?>> writers = new ArrayList<>();
        for (GdriveImportSectionCode c : GdriveImportSectionCode.values()) {
            writers.add(writer(c));
        }
        return new GdriveImportCoordinator(store, drive, tempFiles, terminator, Runnable::run, sections,
                c -> () -> { }, wb -> new ParseCache(g -> null), 20, writers);
    }

    private void await() throws InterruptedException {
        assertThat(finished.await(20, TimeUnit.SECONDS)).as("job finished").isTrue();
    }

    @Test
    void jobTargetingRoomsRunsOnlyRoomsAndSubmitsNoOtherSection() throws Exception {
        InMemorySectionStore store = store(GdriveImportMode.IMPORT_ONLY, List.of("ROOMS"),
                GdriveImportSectionCode.ROOMS);
        GdriveImportCoordinator c = coordinator(store);

        c.dispatch(7L);
        await();

        assertThat(store.row(GdriveImportSectionCode.ROOMS).status).isEqualTo(GdriveImportSectionStatus.COMPLETED);
        assertThat(events).containsExactly("parse:ROOMS", "write:ROOMS");
        for (GdriveImportSectionCode other : GdriveImportSectionCode.values()) {
            if (other != GdriveImportSectionCode.ROOMS) {
                assertThat(events).as(other.name()).noneMatch(e -> e.endsWith(":" + other.name()));
            }
        }
        verify(drive).fetchWorkbook(any(), any());
    }

    @Test
    void targetedSectionDoesNotWaitForDependenciesOutsideTheJob() throws Exception {
        // ESTIMATE depends on ROOMS, which is not part of this job: it still runs
        InMemorySectionStore store = store(GdriveImportMode.IMPORT_ONLY, List.of("ESTIMATE"),
                GdriveImportSectionCode.ESTIMATE);
        GdriveImportCoordinator c = coordinator(store);

        c.dispatch(7L);
        await();

        assertThat(store.row(GdriveImportSectionCode.ESTIMATE).status)
                .isEqualTo(GdriveImportSectionStatus.COMPLETED);
        assertThat(events).containsExactly("parse:ESTIMATE", "write:ESTIMATE");
    }

    @Test
    void deleteImportedJobNeverCallsTheDriveClientAndDoesNotParse() throws Exception {
        InMemorySectionStore store = store(GdriveImportMode.DELETE_IMPORTED, List.of("ROOMS"),
                GdriveImportSectionCode.ROOMS);
        GdriveImportCoordinator c = coordinator(store);

        c.dispatch(7L);
        await();

        verifyNoInteractions(drive);
        verify(drive, never()).fetchWorkbook(any(), any());
        assertThat(store.row(GdriveImportSectionCode.ROOMS).status).isEqualTo(GdriveImportSectionStatus.COMPLETED);
        assertThat(events).containsExactly("delete:ROOMS");
    }
}
