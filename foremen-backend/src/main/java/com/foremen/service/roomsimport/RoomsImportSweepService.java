package com.foremen.service.roomsimport;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.foremen.config.roomsimport.RoomsImportProperties;
import com.foremen.dao.RoomsImportJobDao;
import com.foremen.dao.model.RoomsImportJobEntity;
import com.foremen.service.image.ImageStorage;

import lombok.extern.slf4j.Slf4j;

/**
 * FOR-05-02 (Requirements 2.4, 16.3, 19.6, 24.7) — the cleanup and recovery sweep.
 *
 * <ol>
 *   <li><b>Stuck jobs</b> — an active job whose last update is older than {@code ttl.stuck-timeout} is
 *       failed with {@code error.roomsimport.failed.timeout} through
 *       {@link RoomsImportJobTerminator#fail}, so a crashed worker or a restart never blocks a project
 *       (the status-conditional update makes a worker/sweep race notify at most once).</li>
 *   <li><b>TTL cleanup</b> — terminal jobs past {@code expires_at} are deleted together with their
 *       stored inputs and draft media.</li>
 *   <li><b>Orphan objects</b> — objects under {@code rooms-import/{jobId}/} whose job row no longer
 *       exists (cancelled jobs that wrote late, replaced jobs) and that are older than the stuck
 *       timeout are deleted.</li>
 * </ol>
 *
 * <p>Runs at startup (restart recovery) and on a schedule
 * ({@code foremen.rooms-import.sweep.cron}, default every five minutes). Single-VM deployment: a plain
 * {@code @Scheduled} suffices, like {@code ProcurementOcrSweepService}.
 */
@Slf4j
@Service
public class RoomsImportSweepService {

    private static final Pattern JOB_PREFIX = Pattern.compile("^rooms-import/(\\d+)/.*");

    private final RoomsImportJobDao jobDao;
    private final RoomsImportJobMapper mapper;
    private final RoomsImportJobTerminator terminator;
    private final RoomsImportStorage storage;
    private final RoomsImportProperties properties;
    private final com.foremen.config.estimateai.EstimateAiProperties estimateProperties;
    /** Null in unit tests, which call the DAO through a mock and never flush a persistence context. */
    private final TransactionTemplate transactions;

    public RoomsImportSweepService(RoomsImportJobDao jobDao, RoomsImportJobMapper mapper,
                                   RoomsImportJobTerminator terminator, RoomsImportStorage storage,
                                   RoomsImportProperties properties) {
        this(jobDao, mapper, terminator, storage, properties,
                new com.foremen.config.estimateai.EstimateAiProperties(false, null, 0, 0, null, null, null));
    }

    public RoomsImportSweepService(RoomsImportJobDao jobDao, RoomsImportJobMapper mapper,
                                   RoomsImportJobTerminator terminator, RoomsImportStorage storage,
                                   RoomsImportProperties properties,
                                   com.foremen.config.estimateai.EstimateAiProperties estimateProperties) {
        this(jobDao, mapper, terminator, storage, properties, estimateProperties, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public RoomsImportSweepService(RoomsImportJobDao jobDao, RoomsImportJobMapper mapper,
                                   RoomsImportJobTerminator terminator, RoomsImportStorage storage,
                                   RoomsImportProperties properties,
                                   com.foremen.config.estimateai.EstimateAiProperties estimateProperties,
                                   PlatformTransactionManager transactionManager) {
        this.estimateProperties = estimateProperties;
        this.jobDao = jobDao;
        this.mapper = mapper;
        this.terminator = terminator;
        this.storage = storage;
        this.properties = properties;
        this.transactions = transactionManager == null ? null : new TransactionTemplate(transactionManager);
    }

    /** Restart recovery: fail whatever the previous process left running beyond the timeout. */
    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        sweep();
    }

    @Scheduled(cron = "${foremen.rooms-import.sweep.cron:0 */5 * * * *}")
    public void sweep() {
        run("stuck jobs", this::failStuckJobs);
        run("expired jobs", this::deleteExpiredJobs);
        run("orphan objects", this::deleteOrphanObjects);
    }

    private void run(String what, Runnable step) {
        try {
            step.run();
        } catch (RuntimeException e) {
            log.warn("Rooms import sweep ({}) failed, skipping this run: {}", what, e.getMessage());
        }
    }

    /** @return the number of jobs failed by this pass */
    int failStuckJobs() {
        Duration timeout = properties.ttl().stuckTimeout();
        List<Long> stuck = jobDao.findStuckIds(LocalDateTime.now().minus(timeout), RoomsImportJobDao.TERMINAL);
        int failed = 0;
        for (Long id : stuck) {
            try {
                if (terminator.fail(id, RoomsImportErrors.FAILED_TIMEOUT) == 1) {
                    failed++;
                }
            } catch (RuntimeException e) {
                log.warn("Failed to time out rooms import job {} (continuing): {}", id, e.getMessage());
            }
        }
        // FOR-05-04 (Requirement 18.3): ESTIMATE jobs use the job timeout and their own failure reason.
        Duration estimateTimeout = estimateProperties.timeout();
        for (Long id : jobDao.findStuckEstimateIds(LocalDateTime.now().minus(estimateTimeout),
                RoomsImportJobDao.TERMINAL)) {
            try {
                if (terminator.fail(id, EstimateAiErrors.FAILED_TIMEOUT) == 1) {
                    failed++;
                }
            } catch (RuntimeException e) {
                log.warn("Failed to time out estimate job {} (continuing): {}", id, e.getMessage());
            }
        }
        if (failed > 0) {
            log.info("Rooms import sweep: failed {} stuck job(s)", failed);
        }
        return failed;
    }

    /** @return the number of jobs removed by this pass */
    int deleteExpiredJobs() {
        List<Long> expired = jobDao.findExpiredIds(LocalDateTime.now(), RoomsImportJobDao.TERMINAL);
        int deleted = 0;
        for (Long id : expired) {
            try {
                // deleteByJobId flushes the persistence context. The startup listener calls sweep()
                // on this instance, so a method-level transaction would not start. The template
                // binds an EntityManager before that flush.
                ExpiredRemoval removal = transactions == null
                        ? removeExpiredJob(id)
                        : transactions.execute(status -> removeExpiredJob(id));
                if (removal != null && removal.removed()) {
                    deleted++;
                }
                Set<String> keys = removal == null ? Set.of() : removal.keys();
                storage.deleteNow(keys);
                storage.deleteJobPrefix(id);
            } catch (RuntimeException e) {
                log.warn("Failed to clean up expired rooms import job {} (continuing): {}", id, e.getMessage());
            }
        }
        if (deleted > 0) {
            log.info("Rooms import sweep: removed {} expired job(s)", deleted);
        }
        return deleted;
    }

    /** Loads the job's object keys and deletes the row. Must run inside a transaction. */
    private ExpiredRemoval removeExpiredJob(Long id) {
        RoomsImportJobEntity job = jobDao.findById(id).orElse(null);
        Set<String> keys = job == null ? Set.of() : mapper.objectKeys(job);
        return new ExpiredRemoval(jobDao.deleteByJobId(id) > 0, keys);
    }

    private record ExpiredRemoval(boolean removed, Set<String> keys) {
    }

    /** @return the number of orphan objects deleted */
    int deleteOrphanObjects() {
        Instant now = Instant.now();
        Duration minAge = properties.ttl().stuckTimeout();
        Map<Long, Boolean> jobExists = new LinkedHashMap<>();
        int deleted = 0;
        for (ImageStorage.StoredObject object : storage.listAll()) {
            Matcher m = JOB_PREFIX.matcher(object.key());
            if (!m.matches()) {
                continue;
            }
            Long jobId = Long.valueOf(m.group(1));
            boolean exists = jobExists.computeIfAbsent(jobId, jobDao::existsById);
            // Young objects may belong to a job that is being created (row not yet committed).
            if (!exists && RoomsImportStorage.olderThan(object, minAge, now)) {
                storage.deleteNow(List.of(object.key()));
                deleted++;
            }
        }
        if (deleted > 0) {
            log.info("Rooms import sweep: deleted {} orphan object(s)", deleted);
        }
        return deleted;
    }
}
