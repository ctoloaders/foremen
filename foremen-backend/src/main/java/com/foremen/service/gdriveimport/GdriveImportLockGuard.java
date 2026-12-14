package com.foremen.service.gdriveimport;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.exception.ForemenApiException;

import lombok.RequiredArgsConstructor;

/**
 * FOR-05-04b (Requirement 3.3, design D10) — the whole-project lock of a Google Drive import, in the
 * pattern of {@code AiProjectLockGuard}. While a project has a non-terminal import job every manual write
 * is refused with {@code 409 error.gdriveImport.locked} (params {@code jobId}, {@code status}). The lock
 * is derived from the job row only, so the terminal update that ends the job lifts it in the same
 * transaction. Reads are never guarded.
 *
 * <p>The import's own writes pass through an {@link ImportContext} scope, see {@link #bypass}.
 */
@Component
@RequiredArgsConstructor
public class GdriveImportLockGuard {

    private static final ThreadLocal<Long> BYPASS_PROJECT = new ThreadLocal<>();

    private final GdriveImportJobDao jobDao;

    /**
     * Refuses the write when the project has a non-terminal import job.
     *
     * @param projectId the project being written; {@code null} is ignored
     * @throws ForemenApiException 409 {@code error.gdriveImport.locked}
     */
    public void assertUnlocked(Long projectId) {
        if (projectId == null || projectId.equals(BYPASS_PROJECT.get())) {
            return;
        }
        jobDao.findActiveByProjectId(projectId).ifPresent(job -> {
            throw locked(job);
        });
    }

    /**
     * {@code true} while the calling thread runs inside the {@link #bypass} scope of this project, that is,
     * when the write is the import's own. Writers of other services use it to suppress the notifications and
     * invitations an import must not produce (Requirement 8.6).
     */
    public static boolean inImportScope(Long projectId) {
        return projectId != null && projectId.equals(BYPASS_PROJECT.get());
    }

    /** {@code true} when the project currently has a non-terminal import job. */
    public boolean isLocked(Long projectId) {
        return projectId != null && !projectId.equals(BYPASS_PROJECT.get())
                && jobDao.findActiveByProjectId(projectId).isPresent();
    }

    /**
     * {@code true} while the current thread runs inside the {@link #bypass} scope of this project, that is,
     * the write is made by the import job itself. Child-entity services use it to accept the import's own
     * writes into a project that is still {@code DRAFT} (task 4.11).
     */
    public boolean isImporting(Long projectId) {
        return projectId != null && projectId.equals(BYPASS_PROJECT.get());
    }

    /**
     * Opens a scope in which the job may write its own project. The job must be the project's active
     * import job, otherwise the call fails with the lock error. Close it in a {@code try-with-resources}.
     */
    public Scope bypass(ImportContext context) {
        if (context == null) {
            return () -> { };
        }
        GdriveImportJobEntity active = jobDao.findActiveByProjectId(context.projectId()).orElse(null);
        if (active != null && !active.getId().equals(context.jobId())) {
            throw locked(active);
        }
        Long previous = BYPASS_PROJECT.get();
        BYPASS_PROJECT.set(context.projectId());
        return () -> {
            if (previous == null) {
                BYPASS_PROJECT.remove();
            } else {
                BYPASS_PROJECT.set(previous);
            }
        };
    }

    /** A bypass scope; {@link #close()} restores the previous state. */
    @FunctionalInterface
    public interface Scope extends AutoCloseable {
        @Override
        void close();
    }

    private static ForemenApiException locked(GdriveImportJobEntity job) {
        Map<String, Object> named = new LinkedHashMap<>();
        named.put("jobId", job.getId());
        named.put("status", job.getStatus() == null ? null : job.getStatus().name());
        return new ForemenApiException(HttpStatus.CONFLICT, GdriveImportErrors.LOCKED).withParams(named);
    }
}
