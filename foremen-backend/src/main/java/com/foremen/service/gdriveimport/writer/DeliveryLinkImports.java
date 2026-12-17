package com.foremen.service.gdriveimport.writer;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import com.foremen.service.gdriveimport.report.ReportCodes;
import com.foremen.service.gdriveimport.section.SectionContext;

/**
 * FOR-05-04d task 3.2 - runs the product-by-link imports of the delivery rows in the background of the section.
 *
 * <p>A link is submitted after its row is written and committed. At most {@code threads} run at once, each is
 * bounded by {@code timeout} from the moment it starts, and a failure or timeout only adds a
 * {@code deliveryLinkImportFailed} report entry: the row and its link are never touched. {@link #drain} waits for
 * the submitted imports, so the section finishes after they do; it stops them at once when the job is cancelled.
 * In stub mode nothing is submitted, so no network is used.
 */
final class DeliveryLinkImports {

    static final int DEFAULT_THREADS = 3;
    static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(45);
    private static final long POLL_MILLIS = 50;

    /** One link to import for a created material. */
    record Task(Long materialId, String url, String name, int row) {
    }

    private record Running(Task task, Future<?> future, AtomicLong startedNanos) {
    }

    private final ProductLinkImporter importer;
    private final boolean stub;
    private final int threads;
    private final Duration timeout;
    private final List<Running> running = new ArrayList<>();
    private final AtomicInteger filled = new AtomicInteger();
    private final AtomicInteger failed = new AtomicInteger();
    private ExecutorService executor;

    DeliveryLinkImports(ProductLinkImporter importer, boolean stub, int threads, Duration timeout) {
        this.importer = importer;
        this.stub = stub;
        this.threads = Math.max(1, threads);
        this.timeout = timeout;
    }

    /** Queues one link; a no-op in stub mode, without a link or without a material. */
    synchronized void submit(SectionContext context, Task task) {
        if (stub || importer == null || task.materialId() == null || task.url() == null || task.url().isBlank()) {
            return;
        }
        if (executor == null) {
            executor = Executors.newFixedThreadPool(threads, r -> {
                Thread t = new Thread(r, "gdrive-delivery-link");
                t.setDaemon(true);
                return t;
            });
        }
        AtomicLong started = new AtomicLong();
        Future<?> future = executor.submit(() -> {
            if (context.isCancelled()) {
                return null;
            }
            started.set(System.nanoTime());
            if (!importer.needsImport(task.materialId())) {
                return null;
            }
            ProductLinkImporter.Result result = importer.fill(task.materialId(), task.url().trim());
            if (result.any()) {
                filled.incrementAndGet();
            } else {
                throw new IllegalStateException("nothingFound");
            }
            return null;
        });
        running.add(new Running(task, future, started));
    }

    /**
     * Waits for every submitted import. Failures and timeouts are reported and swallowed; a cancelled job stops
     * the remaining imports and throws {@code JobCancelledException}.
     */
    void drain(SectionContext context) {
        try {
            List<Running> snapshot;
            synchronized (this) {
                snapshot = List.copyOf(running);
            }
            for (Running r : snapshot) {
                await(context, r);
            }
        } finally {
            stop();
        }
    }

    private void await(SectionContext context, Running r) {
        while (true) {
            if (context.isCancelled()) {
                stop();
                context.throwIfCancelled();
            }
            try {
                r.future().get(POLL_MILLIS, TimeUnit.MILLISECONDS);
                return;
            } catch (TimeoutException waiting) {
                long started = r.startedNanos().get();
                if (started != 0 && System.nanoTime() - started > timeout.toNanos()) {
                    r.future().cancel(true);
                    fail(context, r.task(), "timeout");
                    return;
                }
            } catch (ExecutionException ex) {
                Throwable cause = ex.getCause() == null ? ex : ex.getCause();
                fail(context, r.task(), reason(cause));
                return;
            } catch (java.util.concurrent.CancellationException cancelled) {
                return;
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                stop();
                return;
            }
        }
    }

    private static String reason(Throwable cause) {
        String message = cause.getMessage();
        if (cause instanceof IllegalStateException && "nothingFound".equals(message)) {
            return "nothingFound";
        }
        return cause.getClass().getSimpleName();
    }

    private void fail(SectionContext context, Task task, String reason) {
        failed.incrementAndGet();
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("name", task.name());
        params.put("reason", reason);
        context.report().entry(ReportCodes.DELIVERY_LINK_IMPORT_FAILED, DeliveriesSectionWriter.SHEET, task.row(),
                params);
    }

    private synchronized void stop() {
        for (Running r : running) {
            r.future().cancel(true);
        }
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    int filledCount() {
        return filled.get();
    }

    int failedCount() {
        return failed.get();
    }
}
