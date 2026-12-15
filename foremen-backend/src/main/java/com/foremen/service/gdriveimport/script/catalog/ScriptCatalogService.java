package com.foremen.service.gdriveimport.script.catalog;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.dao.ScriptVersionDao;
import com.foremen.dao.model.GdriveImportSectionStatus;
import com.foremen.dao.model.ScriptVersionEntity;
import com.foremen.dao.model.ScriptVersionStatus;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.gdriveimport.parse.ParseGroup;

import lombok.RequiredArgsConstructor;

/**
 * FOR-05-04c (Requirements 1.1, 2.1, 2.2, 2.4; design A4, B1) - the script version catalog: the order in which
 * the versions of a group are tried, the attempt counters, and the per-project last successful version.
 */
@Service
@RequiredArgsConstructor
public class ScriptCatalogService {

    private final ScriptVersionDao versionDao;

    /** The minimal view of a version the ordering needs. */
    public record Candidate(Long id, int versionNo, int successCount, ScriptVersionStatus status) {
    }

    /**
     * Pure ordering of design A4: only {@code ACTIVE} candidates; the last successful version of the
     * project first (when it is among them), then the rest by descending success count, ties by ascending
     * version number.
     *
     * @param lastSuccessfulId id of the project's last successful version, may be {@code null}
     */
    public static List<Candidate> order(List<Candidate> candidates, Long lastSuccessfulId) {
        List<Candidate> active = new ArrayList<>();
        for (Candidate c : candidates) {
            if (c.status() == ScriptVersionStatus.ACTIVE) {
                active.add(c);
            }
        }
        active.sort(Comparator.comparingInt(Candidate::successCount).reversed()
                .thenComparingInt(Candidate::versionNo));
        if (lastSuccessfulId != null) {
            for (int i = 0; i < active.size(); i++) {
                if (lastSuccessfulId.equals(active.get(i).id())) {
                    active.add(0, active.remove(i));
                    break;
                }
            }
        }
        return active;
    }

    /** The {@code ACTIVE} versions of the group in the order they must be tried for the project. */
    @Transactional(readOnly = true)
    public List<ScriptVersionEntity> attemptOrder(ParseGroup group, Long projectId) {
        List<ScriptVersionEntity> active = versionDao
                .findByGroupCodeAndStatusOrderByVersionNoDesc(group.code(), ScriptVersionStatus.ACTIVE);
        List<Candidate> candidates = active.stream()
                .map(v -> new Candidate(v.getId(), v.getVersionNo(), v.getSuccessCount(), v.getStatus())).toList();
        Long last = lastSuccessfulVersion(projectId, group).map(ScriptVersionEntity::getId).orElse(null);
        Map<Long, ScriptVersionEntity> byId = new HashMap<>();
        active.forEach(v -> byId.put(v.getId(), v));
        return order(candidates, last).stream().map(c -> byId.get(c.id())).toList();
    }

    /**
     * Updates the success or failure count and the matching timestamp. Joins the caller's transaction, so
     * the counters and the caller's outcome commit or roll back together.
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public void recordAttempt(Long versionId, boolean passed) {
        Instant now = Instant.now();
        int rows = passed ? versionDao.incrementSuccess(versionId, now) : versionDao.incrementFailure(versionId, now);
        if (rows == 0) {
            throw new IllegalArgumentException("Unknown script version " + versionId);
        }
    }

    public static final String LAST_ACTIVE_VERSION = "error.gdriveScript.lastActiveVersion";
    public static final String NOT_FOUND = "error.gdriveScript.notFound";

    /** FOR-05-04c (Requirement 7.1): every version of every group, ordered by group code and version number. */
    @Transactional(readOnly = true)
    public List<ScriptVersionEntity> listAll() {
        return versionDao.findAllByOrderByGroupCodeAscVersionNoAsc();
    }

    /**
     * FOR-05-04c (Requirements 7.2-7.4): marks an {@code ACTIVE} version {@code INACTIVE}. Refuses with
     * 409 {@code error.gdriveScript.lastActiveVersion} when it is the last {@code ACTIVE} version of its
     * group. Deactivating an already inactive version is a no-op.
     */
    @Transactional
    public ScriptVersionEntity deactivate(Long versionId) {
        ScriptVersionEntity version = versionDao.findById(versionId)
                .orElseThrow(() -> new ForemenApiException(HttpStatus.NOT_FOUND, NOT_FOUND));
        if (version.getStatus() != ScriptVersionStatus.ACTIVE) {
            return version;
        }
        int active = versionDao.findByGroupCodeAndStatusOrderByVersionNoDesc(version.getGroupCode(),
                ScriptVersionStatus.ACTIVE).size();
        if (active <= 1) {
            throw new ForemenApiException(HttpStatus.CONFLICT, LAST_ACTIVE_VERSION);
        }
        version.setStatus(ScriptVersionStatus.INACTIVE);
        return versionDao.save(version);
    }

    /**
     * The version of the group used by the project's latest terminal successful section row
     * ({@code COMPLETED} / {@code COMPLETED_WITH_WARNINGS}), or empty.
     */
    @Transactional(readOnly = true)
    public Optional<ScriptVersionEntity> lastSuccessfulVersion(Long projectId, ParseGroup group) {
        if (projectId == null) {
            return Optional.empty();
        }
        List<Long> ids = versionDao.findLastSuccessfulVersionIds(projectId, group.code(),
                List.of(GdriveImportSectionStatus.COMPLETED, GdriveImportSectionStatus.COMPLETED_WITH_WARNINGS),
                PageRequest.of(0, 1));
        return ids.isEmpty() ? Optional.empty() : versionDao.findById(ids.get(0));
    }
}
