package com.foremen.service.gdriveimport.decision;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.dao.DecisionDao;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.GdriveImportSectionDao;
import com.foremen.dao.model.DecisionEntity;
import com.foremen.dao.model.DecisionStatus;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.gdriveimport.GdriveImportDispatcher;
import com.foremen.service.gdriveimport.GdriveImportErrors;

import lombok.extern.slf4j.Slf4j;

/**
 * FOR-05-04c (Requirements 24.2, 24.8, 24.15, 25.2-25.4, 25.7, 25.9; design G3) - stores, answers and expires
 * the decisions of an import job. Generic over the decision code and the unit: it knows nothing about money
 * or floor areas beyond the candidate list it is given.
 *
 * <ul>
 *   <li>{@link #raise}: inserts a {@code PENDING} row, or reuses the job's pending row for the same code;
 *       with {@code decision-auto} it resolves the new row at once with the recommended candidate.</li>
 *   <li>{@link #resolve}: validates, answers once with a status-conditional update, puts the section that
 *       raised the decision back to {@code WAITING}, the job back to {@code RUNNING}, and dispatches the
 *       coordinator after the commit.</li>
 *   <li>{@link #resolvedFor}, {@link #expire}.</li>
 * </ul>
 *
 * <p>The decisions table is a technical table: no ABAC resource is seeded for it (the endpoint is guarded by
 * {@code PROJECTS}).
 */
@Slf4j
@Service
public class GdriveImportDecisionService {

    public static final String METHOD_USER = "USER";
    public static final String METHOD_AUTO = "AUTO";

    private final DecisionDao decisionDao;
    private final GdriveImportJobDao jobDao;
    private final GdriveImportSectionDao sectionDao;
    private final GdriveImportProperties props;
    /** Lazy: the coordinator (the dispatcher) depends on the writers, which depend on this service. */
    private final ObjectProvider<GdriveImportDispatcher> dispatcher;

    public GdriveImportDecisionService(DecisionDao decisionDao, GdriveImportJobDao jobDao,
                                       GdriveImportSectionDao sectionDao, GdriveImportProperties props,
                                       ObjectProvider<GdriveImportDispatcher> dispatcher) {
        this.decisionDao = decisionDao;
        this.jobDao = jobDao;
        this.sectionDao = sectionDao;
        this.props = props;
        this.dispatcher = dispatcher;
    }

    /** {@link #raise(Long, String, String, String, Map, DecisionCandidates.Result)} for a thrown exception. */
    public DecisionEntity raise(Long jobId, DecisionRequiredException e) {
        return raise(jobId, e.section(), e.unit(), e.request().code(), e.request().details(), e.candidates());
    }

    /**
     * Stores the decision of a section. Reuses the job's {@code PENDING} decision of the same code (a rerun
     * of the section raises the same question). WHEN {@code decision-auto} is on, the new decision is
     * resolved at once with the recommended candidate, as the job's user and the method {@code AUTO}; the
     * returned entity is then {@code RESOLVED} and the caller continues instead of pausing.
     *
     * @return the pending row, or the resolved row in auto mode
     */
    public DecisionEntity raise(Long jobId, String section, String unit, String code, Map<String, Object> details,
                                DecisionCandidates.Result candidates) {
        Optional<DecisionEntity> existing = pending(jobId, code);
        if (existing.isPresent()) {
            return existing.get();
        }
        DecisionEntity d = new DecisionEntity();
        d.setJobId(jobId);
        d.setSectionCode(section);
        d.setDecisionCode(code);
        d.setUnit(unit);
        d.setStatus(DecisionStatus.PENDING);
        d.setCandidates(candidateMaps(candidates));
        d.setDetails(details == null || details.isEmpty() ? null : details);
        d.setRecommendedCode(candidates.recommendedCode());
        try {
            d = decisionDao.saveAndFlush(d);
        } catch (DataIntegrityViolationException race) {
            // a concurrent raise won the partial unique index (job_id, decision_code) WHERE PENDING
            return pending(jobId, code).orElseThrow(() -> race);
        }
        if (props.decisionAuto()) {
            return autoResolve(d, candidates);
        }
        return d;
    }

    /**
     * Answers a decision (Requirement 25.2-25.4).
     *
     * @throws ForemenApiException 404 {@code decisionNotFound}, 409 {@code decisionNotPending} (not
     *         {@code PENDING}, not of the project's active job, or lost a concurrent submission), 400
     *         {@code decisionChoiceInvalid}
     */
    @Transactional
    public DecisionEntity resolve(Long projectId, Long decisionId, String choice, Long userId) {
        DecisionEntity d = decisionDao.findById(decisionId).orElseThrow(
                () -> new ForemenApiException(HttpStatus.NOT_FOUND, GdriveImportErrors.DECISION_NOT_FOUND));
        Long activeJobId = jobDao.findActiveByProjectId(projectId).map(GdriveImportJobEntity::getId).orElse(null);
        if (activeJobId == null || !activeJobId.equals(d.getJobId()) || d.getStatus() != DecisionStatus.PENDING) {
            throw notPending();
        }
        Map<String, Object> candidate = candidateOf(d, choice);
        if (candidate == null) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, GdriveImportErrors.DECISION_CHOICE_INVALID);
        }
        BigDecimal value = valueOf(candidate);
        if (decisionDao.resolvePending(d.getId(), choice, value, userId, METHOD_USER, Instant.now()) == 0) {
            throw notPending();
        }
        resume(d);
        Long jobId = d.getJobId();
        afterCommit(() -> dispatch(jobId));
        return decisionDao.findById(decisionId).orElseThrow();
    }

    /** The job's resolved decision of {@code code}, newest first, or empty. */
    public Optional<DecisionEntity> resolvedFor(Long jobId, String code) {
        return decisionDao.findFirstByJobIdAndDecisionCodeAndStatusOrderByIdDesc(jobId, code,
                DecisionStatus.RESOLVED);
    }

    /** {@code PENDING} decisions of the job become {@code EXPIRED} (cancel, timeout); returns the rows changed. */
    @Transactional
    public int expire(Long jobId) {
        return decisionDao.expirePending(jobId, Instant.now());
    }

    private DecisionEntity autoResolve(DecisionEntity d, DecisionCandidates.Result candidates) {
        Long userId = jobDao.findById(d.getJobId()).map(GdriveImportJobEntity::getCreatedById).orElse(null);
        DecisionCandidates.Candidate rec = candidates.recommended();
        if (decisionDao.resolvePending(d.getId(), rec.code(), rec.value(), userId, METHOD_AUTO,
                Instant.now()) == 0) {
            log.debug("Gdrive import {}: auto decision {} was answered meanwhile", d.getJobId(), d.getId());
        }
        return decisionDao.findById(d.getId()).orElse(d);
    }

    /** Section raised the decision back to WAITING, the job back to RUNNING (Requirement 25.4). */
    private void resume(DecisionEntity d) {
        sectionDao.resetAwaitingDecision(d.getJobId(), d.getSectionCode());
        jobDao.resumeFromDecision(d.getJobId());
    }

    private void dispatch(Long jobId) {
        try {
            GdriveImportDispatcher target = dispatcher.getIfAvailable();
            if (target != null) {
                target.dispatch(jobId);
            }
        } catch (RuntimeException e) {
            log.warn("Gdrive import {}: dispatch after decision failed: {}", jobId, e.toString());
        }
    }

    private Optional<DecisionEntity> pending(Long jobId, String code) {
        return decisionDao.findFirstByJobIdAndDecisionCodeAndStatusOrderByIdDesc(jobId, code,
                DecisionStatus.PENDING);
    }

    private static ForemenApiException notPending() {
        return new ForemenApiException(HttpStatus.CONFLICT, GdriveImportErrors.DECISION_NOT_PENDING);
    }

    private static List<Map<String, Object>> candidateMaps(DecisionCandidates.Result candidates) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (DecisionCandidates.Candidate c : candidates.candidates()) {
            out.add(c.toMap());
        }
        return out;
    }

    /** The stored candidate that carries {@code choice} as its code or one of its merged codes. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> candidateOf(DecisionEntity d, String choice) {
        if (choice == null || choice.isBlank() || d.getCandidates() == null) {
            return null;
        }
        for (Map<String, Object> c : d.getCandidates()) {
            Object codes = c.get("codes");
            if (choice.equals(c.get("code")) || (codes instanceof List<?> l && l.contains(choice))) {
                return c;
            }
        }
        return null;
    }

    private static BigDecimal valueOf(Map<String, Object> candidate) {
        Object v = candidate.get("value");
        return v == null ? null : new BigDecimal(v.toString());
    }

    private static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }
}
