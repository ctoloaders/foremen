package com.foremen.service.procurement;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.foremen.dao.PurchasePositionDao;
import com.foremen.dao.model.AnalogSearchSnapshot;
import com.foremen.service.procurement.ProjectMaterialAiService.AnalogLink;
import com.foremen.dao.model.AnalogSearchSnapshot.Hit;

import jakarta.annotation.PreDestroy;

/**
 * FOR-11-07b bug-report R2 #15/#16: the analog search runs in the background. Stage 1 stores the links (shown as
 * text at once); stage 2 opens the pages in parallel and fills the picture and the price, one hit at a time
 * ({@code done} of {@code total}). The state of a position's search lives in {@code purchase_positions
 * .analog_search_last}, so a reopened card shows the progress and the hits ready so far; a search without a
 * position is kept in memory for {@link #MEMORY_TTL}. One running search per position and side at a time.
 *
 * <p>FOR-11-02 bug-report Round 8 #5: the two sides keep their searches apart. The client's search is stored in
 * {@code analog_search_last} and is visible to both sides; the staff search is stored in {@code analog_search_staff}
 * and is visible to staff only. A staff search never replaces the client's, and both sides can run at once.
 *
 * <p>The caller's access is checked before {@link #start}; the background thread writes without a security context.
 */
@Component
public class AnalogSearchJobs {

    private static final Logger log = LoggerFactory.getLogger(AnalogSearchJobs.class);
    static final Duration MEMORY_TTL = Duration.ofMinutes(30);
    /** A page that does not answer within this time is dropped. */
    private static final long PAGE_SECONDS = 12;

    private final ProjectMaterialAiService ai;
    private final PurchasePositionDao positionDao;
    private final TransactionTemplate tx;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager entityManager;
    private final Map<String, Entry> memory = new ConcurrentHashMap<>();
    private final Map<String, String> runningByPosition = new ConcurrentHashMap<>();

    /** Who ran the search: the client (and any non-staff caller) or staff (ADMIN, MANAGER, BUYER). */
    public enum Side { CLIENT, STAFF }

    private static String key(Long positionId, Side side) {
        return positionId + ":" + side;
    }

    /**
     * The search a caller sees: the client column for a client; for staff the newer (by {@code searchedAt}) of the
     * client and the staff column.
     */
    public static AnalogSearchSnapshot visibleTo(boolean staff, AnalogSearchSnapshot client,
                                                 AnalogSearchSnapshot manager) {
        if (!staff || manager == null) {
            return client;
        }
        if (client == null) {
            return manager;
        }
        return searchedAt(manager).isBefore(searchedAt(client)) ? client : manager;
    }

    private static OffsetDateTime searchedAt(AnalogSearchSnapshot s) {
        try {
            return s.searchedAt() == null ? OffsetDateTime.MIN : OffsetDateTime.parse(s.searchedAt());
        } catch (RuntimeException ex) {
            return OffsetDateTime.MIN;
        }
    }

    private record Entry(AnalogSearchSnapshot snapshot, Instant at) {
    }

    public AnalogSearchJobs(ProjectMaterialAiService ai, PurchasePositionDao positionDao,
                            PlatformTransactionManager transactionManager) {
        this.ai = ai;
        this.positionDao = positionDao;
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Starts a search and returns its first state (RUNNING, no links yet). */
    public AnalogSearchSnapshot start(String query, Long positionId, Side side) {
        purge();
        if (positionId != null) {
            String running = runningByPosition.get(key(positionId, side));
            if (running != null) {
                AnalogSearchSnapshot current = read(positionId, side);
                if (current != null && AnalogSearchSnapshot.RUNNING.equals(current.status())) {
                    return current;
                }
            }
        }
        String jobId = UUID.randomUUID().toString();
        AnalogSearchSnapshot first = new AnalogSearchSnapshot(query, OffsetDateTime.now().toString(), List.of(),
                AnalogSearchSnapshot.RUNNING, 0, 0, jobId);
        if (positionId != null) {
            runningByPosition.put(key(positionId, side), jobId);
        }
        save(positionId, side, first);
        executor.submit(() -> run(query, positionId, side, first));
        return first;
    }

    /** The in-memory search of {@code jobId} (searches without a position); {@code null} when unknown or expired. */
    public AnalogSearchSnapshot find(String jobId) {
        purge();
        Entry entry = memory.get(jobId);
        return entry == null ? null : entry.snapshot();
    }

    private void run(String query, Long positionId, Side side, AnalogSearchSnapshot first) {
        Progress progress = new Progress(first, List.of());
        ExecutorService pages = Executors.newVirtualThreadPerTaskExecutor();
        List<Future<?>> futures = new ArrayList<>();
        try {
            // Batch 0 is shown and checked at once; later batches top the list up to LINK_LIMIT while pages load
            // (dead and foreign pages are dropped, so a third batch may be needed).
            // Batches 0 and 1 run at once (one grounded call takes ~20 s); whichever answers first is shown first.
            java.util.concurrent.CompletionService<List<AnalogLink>> calls =
                    new java.util.concurrent.ExecutorCompletionService<>(pages);
            calls.submit(() -> ai.searchLinks(query, 0));
            calls.submit(() -> ai.searchLinks(query, 1));
            int pendingCalls = 2;
            for (int batch = 0; batch < 3 && progress.size() < ProjectMaterialAiService.LINK_LIMIT; batch++) {
                List<AnalogLink> found;
                if (pendingCalls == 0) {
                    found = ai.searchLinks(query, batch);
                } else {
                    pendingCalls--;
                    try {
                        found = calls.take().get();
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        break;
                    } catch (java.util.concurrent.ExecutionException ex) {
                        found = List.of();
                    }
                }
                List<int[]> added = new ArrayList<>();
                for (AnalogLink link : found) {
                    int index = progress.add(link, ProjectMaterialAiService.LINK_LIMIT);
                    if (index >= 0) {
                        added.add(new int[] { index });
                        int i = index;
                        futures.add(pages.submit(() -> {
                            ProjectMaterialAiService.Hit enriched = null;
                            try {
                                enriched = ai.enrich(link);
                            } catch (RuntimeException ex) {
                                log.debug("Analog page failed: {}", ex.toString());
                            }
                            save(positionId, side, progress.complete(i, enriched));
                        }));
                    }
                }
                save(positionId, side, progress.snapshot(AnalogSearchSnapshot.RUNNING));
                if (found.isEmpty() && pendingCalls == 0) {
                    break;
                }
            }
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(PAGE_SECONDS);
            for (Future<?> f : futures) {
                try {
                    f.get(Math.max(1, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                } catch (Exception ignored) {
                    // a slow page is dropped below
                }
            }
            save(positionId, side, progress.finish());
        } catch (RuntimeException ex) {
            log.warn("Analog search failed: {}", ex.toString());
            save(positionId, side, new AnalogSearchSnapshot(query, first.searchedAt(), List.of(),
                    AnalogSearchSnapshot.FAILED, 0, 0, first.jobId()));
        } finally {
            pages.shutdownNow();
            if (positionId != null) {
                runningByPosition.remove(key(positionId, side), first.jobId());
            }
        }
    }

    /** Thread-safe progress of one search: the hits in search order, each replaced once its page is checked. */
    static final class Progress {
        private final AnalogSearchSnapshot first;
        private final List<Hit> hits = new ArrayList<>();
        private final List<Boolean> dropped = new ArrayList<>();
        private int done;
        private boolean finished;

        Progress(AnalogSearchSnapshot first, List<Hit> initial) {
            this.first = first;
            for (Hit h : initial) {
                hits.add(h);
                dropped.add(false);
            }
        }

        /** Links that are still shown (dropped pages do not count toward the limit). */
        synchronized int size() {
            int live = 0;
            for (Boolean d : dropped) {
                if (!d) {
                    live++;
                }
            }
            return live;
        }

        /** Adds a link found by a later batch; -1 when it is a duplicate or the list is full. */
        synchronized int add(AnalogLink link, int limit) {
            if (size() >= limit || hits.stream().anyMatch(h -> h.url().equals(link.url()))) {
                return -1;
            }
            hits.add(new Hit(link.title(), link.url(), null, null, null, null, link.shop(), false));
            dropped.add(false);
            return hits.size() - 1;
        }

        synchronized AnalogSearchSnapshot complete(int index, ProjectMaterialAiService.Hit enriched) {
            if (finished || Boolean.TRUE.equals(hits.get(index).checked()) || dropped.get(index)) {
                return snapshot(finished ? AnalogSearchSnapshot.DONE : AnalogSearchSnapshot.RUNNING);
            }
            done++;
            // null: not a Polish shop or the redirect could not be followed (R3 #2); a refused page comes back as a
            // plain link with its real address and shop.
            if (enriched == null || duplicate(index, enriched.url())) {
                dropped.set(index, true);
            } else {
                hits.set(index, new Hit(enriched.title(), enriched.url(), null, enriched.imageUrl(),
                        enriched.manufacturer(), enriched.price(), enriched.seller(), true));
            }
            return snapshot(AnalogSearchSnapshot.RUNNING);
        }

        /** Pages still unchecked at the deadline are dropped; the search is DONE. */
        synchronized AnalogSearchSnapshot finish() {
            for (int i = 0; i < hits.size(); i++) {
                if (!Boolean.TRUE.equals(hits.get(i).checked())) {
                    dropped.set(i, true);
                }
            }
            done = hits.size();
            finished = true;
            return snapshot(AnalogSearchSnapshot.DONE);
        }

        private boolean duplicate(int index, String url) {
            for (int i = 0; i < hits.size(); i++) {
                if (i != index && !dropped.get(i) && Boolean.TRUE.equals(hits.get(i).checked())
                        && url.equals(hits.get(i).url())) {
                    return true;
                }
            }
            return false;
        }

        synchronized AnalogSearchSnapshot snapshot(String status) {
            List<Hit> visible = new ArrayList<>();
            for (int i = 0; i < hits.size(); i++) {
                if (!dropped.get(i)) {
                    visible.add(hits.get(i));
                }
            }
            return new AnalogSearchSnapshot(first.query(), first.searchedAt(), visible, status, hits.size(), done,
                    first.jobId());
        }
    }

    private AnalogSearchSnapshot read(Long positionId, Side side) {
        return tx.execute(s -> positionDao.findById(positionId)
                .map(p -> side == Side.STAFF ? p.getAnalogSearchStaff() : p.getAnalogSearchLast()).orElse(null));
    }
    private synchronized void save(Long positionId, Side side, AnalogSearchSnapshot snapshot) {
        if (positionId == null) {
            memory.put(snapshot.jobId(), new Entry(snapshot, Instant.now()));
            return;
        }
        String current = runningByPosition.get(key(positionId, side));
        // A newer search of the same position replaced this one: do not overwrite it.
        if (current != null && !current.equals(snapshot.jobId())) {
            return;
        }
        // Only the JSON column is written (no version bump, no audit of the position) — R2 #15.
        tx.executeWithoutResult(s -> {
            com.foremen.dao.model.PurchasePositionEntity p = entityManager.find(
                    com.foremen.dao.model.PurchasePositionEntity.class, positionId);
            if (p == null) {
                return;
            }
            String column = side == Side.STAFF ? "analogSearchStaff" : "analogSearchLast";
            entityManager.createQuery("update PurchasePositionEntity p set p." + column + " = :s where p.id = :id")
                    .setParameter("s", snapshot).setParameter("id", positionId).executeUpdate();
        });
    }

    private void purge() {
        Instant limit = Instant.now().minus(MEMORY_TTL);
        memory.entrySet().removeIf(e -> e.getValue().at().isBefore(limit));
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
