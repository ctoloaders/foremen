package com.foremen.service.gdriveimport.writer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

import com.foremen.service.gdriveimport.report.ImportReportBuilder;
import com.foremen.service.gdriveimport.section.JobCancelledException;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionProgress;

/**
 * FOR-05-04d task 3.2 - the background product-by-link imports of the deliveries section, with a fake importer.
 *
 * <p>Validates: FOR-05-04b Requirement 13 (deliveries section)
 */
class DeliveryLinkImportsTest {

    private final ImportReportBuilder report = new ImportReportBuilder();
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final SectionContext ctx = new SectionContext(7L, 1L, 2L, null, null,
            new SectionProgress(s -> { }, 20), report, cancelled::get);

    /** Fake of the catalogue import: records the calls, can fail, hang or already be filled. */
    private static class Fake implements ProductLinkImporter {
        final List<Long> calls = new CopyOnWriteArrayList<>();
        final Set<Long> filled = ConcurrentHashMap.newKeySet();
        final Set<Long> failing = ConcurrentHashMap.newKeySet();
        final Set<Long> hanging = ConcurrentHashMap.newKeySet();
        final Set<Long> alreadyComplete = ConcurrentHashMap.newKeySet();

        @Override
        public boolean needsImport(Long materialId) {
            return !alreadyComplete.contains(materialId);
        }

        @Override
        public Result fill(Long materialId, String url) throws Exception {
            calls.add(materialId);
            if (hanging.contains(materialId)) {
                Thread.sleep(60_000);
            }
            if (failing.contains(materialId)) {
                throw new java.io.IOException("shop down");
            }
            filled.add(materialId);
            return new Result(true, true);
        }
    }

    private static DeliveryLinkImports.Task task(long id, int row) {
        return new DeliveryLinkImports.Task(id, "https://shop.pl/p/" + id, "Płytka " + id, row);
    }

    private List<Map<String, Object>> failures() {
        List<Map<String, Object>> list = report.build().lists().get("deliveryLinkImportFailed");
        return list == null ? List.of() : list;
    }

    @Test
    void producerAndPictureAreFilledOnSuccessWithoutReport() {
        Fake fake = new Fake();
        DeliveryLinkImports links = new DeliveryLinkImports(fake, false, 2, Duration.ofSeconds(5));
        links.submit(ctx, task(1, 3));
        links.submit(ctx, task(2, 4));
        links.drain(ctx);
        assertThat(fake.filled).containsExactlyInAnyOrder(1L, 2L);
        assertThat(links.filledCount()).isEqualTo(2);
        assertThat(failures()).isEmpty();
    }

    @Test
    void failureAndTimeoutAreReportedAndTheOtherLinksStillRun() {
        Fake fake = new Fake();
        fake.failing.add(1L);
        fake.hanging.add(2L);
        DeliveryLinkImports links = new DeliveryLinkImports(fake, false, 3, Duration.ofMillis(300));
        links.submit(ctx, task(1, 3));
        links.submit(ctx, task(2, 4));
        links.submit(ctx, task(3, 5));
        links.drain(ctx);
        assertThat(fake.filled).containsExactly(3L);
        assertThat(failures()).hasSize(2);
        assertThat(failures()).extracting(m -> m.get("row")).containsExactlyInAnyOrder(3, 4);
        assertThat(failures().stream().map(m -> (Object) ((Map<?, ?>) m.get("params")).get("reason")).toList())
                .containsExactlyInAnyOrder("timeout", "IOException");
        assertThat(links.failedCount()).isEqualTo(2);
    }

    @Test
    void cancelledJobStopsFurtherImports() {
        Fake fake = new Fake();
        fake.hanging.add(1L);
        DeliveryLinkImports links = new DeliveryLinkImports(fake, false, 1, Duration.ofSeconds(30));
        links.submit(ctx, task(1, 3));
        links.submit(ctx, task(2, 4));
        links.submit(ctx, task(3, 5));
        cancelled.set(true);
        assertThatThrownBy(() -> links.drain(ctx)).isInstanceOf(JobCancelledException.class);
        assertThat(fake.calls).doesNotContain(2L, 3L);
        assertThat(failures()).isEmpty();
    }

    @Test
    void stubModeMakesNoCall() {
        Fake fake = new Fake();
        DeliveryLinkImports links = new DeliveryLinkImports(fake, true, 2, Duration.ofSeconds(5));
        links.submit(ctx, task(1, 3));
        links.drain(ctx);
        assertThat(fake.calls).isEmpty();
        assertThat(failures()).isEmpty();
    }

    @Test
    void rerunSkipsMaterialsThatAlreadyHaveProducerAndPicture() {
        Fake fake = new Fake();
        fake.alreadyComplete.add(1L);
        DeliveryLinkImports links = new DeliveryLinkImports(fake, false, 2, Duration.ofSeconds(5));
        links.submit(ctx, task(1, 3));
        links.submit(ctx, task(2, 4));
        links.drain(ctx);
        assertThat(fake.calls).containsExactly(2L);
        assertThat(failures()).isEmpty();
    }

    @Test
    void rowWithoutLinkOrMaterialIsIgnored() {
        Fake fake = new Fake();
        DeliveryLinkImports links = new DeliveryLinkImports(fake, false, 1, Duration.ofSeconds(5));
        links.submit(ctx, new DeliveryLinkImports.Task(1L, " ", "x", 1));
        links.submit(ctx, new DeliveryLinkImports.Task(null, "https://shop.pl/p", "x", 2));
        links.drain(ctx);
        assertThat(fake.calls).isEmpty();
    }
}
