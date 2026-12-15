package com.foremen.service.gdriveimport.action;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.GdriveImportSectionDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.GdriveImportMode;
import com.foremen.dao.model.GdriveImportSectionEntity;
import com.foremen.dao.model.GdriveImportStatus;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.gdriveimport.DriveClient;
import com.foremen.service.gdriveimport.DriveFileMeta;
import com.foremen.service.gdriveimport.GdriveImportDispatcher;
import com.foremen.service.gdriveimport.GdriveImportErrors;
import com.foremen.service.gdriveimport.GdriveImportJobTerminator;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.action.SectionActionRules.Verdict;

import lombok.extern.slf4j.Slf4j;

/**
 * FOR-05-04c (design C2, C3; Requirements 10.2-10.4, 11.1-11.3, 17.1, 17.5) - starts a section action job
 * ({@code IMPORT_ONLY}, {@code IMPORT_AND_ADD}, {@code IMPORT_AND_REPLACE}, {@code DELETE_IMPORTED}) on
 * an existing project. Every named section is checked before anything is persisted, so one refusal
 * refuses the whole request (Requirement 10.3).
 */
@Slf4j
@Service
public class GdriveImportActionService {

    private static final Set<GdriveImportMode> ACTIONS = EnumSet.of(GdriveImportMode.IMPORT_ONLY,
            GdriveImportMode.IMPORT_AND_ADD, GdriveImportMode.IMPORT_AND_REPLACE,
            GdriveImportMode.DELETE_IMPORTED);

    private final DriveClient driveClient;
    private final jakarta.persistence.EntityManager entityManager;
    private final ProjectDao projectDao;
    private final GdriveImportJobDao jobDao;
    private final GdriveImportSectionDao sectionDao;
    private final SectionActionGuard guard;
    private final ImportedDataProbe probe;
    private final GdriveImportJobTerminator terminator;
    private final ObjectProvider<GdriveImportDispatcher> dispatcher;
    private final ZoneId zone;

    /** Uses the default reference-date zone {@code Europe/Warsaw}. */
    public GdriveImportActionService(DriveClient driveClient, ProjectDao projectDao, GdriveImportJobDao jobDao,
                                     GdriveImportSectionDao sectionDao, SectionActionGuard guard,
                                     ImportedDataProbe probe, GdriveImportJobTerminator terminator,
                                     ObjectProvider<GdriveImportDispatcher> dispatcher,
                                     jakarta.persistence.EntityManager entityManager) {
        this(driveClient, projectDao, jobDao, sectionDao, guard, probe, terminator, dispatcher, entityManager,
                null);
    }

    @Autowired
    public GdriveImportActionService(DriveClient driveClient, ProjectDao projectDao, GdriveImportJobDao jobDao,
                                     GdriveImportSectionDao sectionDao, SectionActionGuard guard,
                                     ImportedDataProbe probe, GdriveImportJobTerminator terminator,
                                     ObjectProvider<GdriveImportDispatcher> dispatcher,
                                     jakarta.persistence.EntityManager entityManager,
                                     GdriveImportProperties properties) {
        String zoneId = properties == null ? null : properties.zone();
        this.zone = ZoneId.of(zoneId == null || zoneId.isBlank() ? GdriveImportProperties.DEFAULT_ZONE : zoneId);
        this.entityManager = entityManager;
        this.driveClient = driveClient;
        this.projectDao = projectDao;
        this.jobDao = jobDao;
        this.sectionDao = sectionDao;
        this.guard = guard;
        this.probe = probe;
        this.terminator = terminator;
        this.dispatcher = dispatcher;
    }

    /**
     * Validates and starts a section action job.
     *
     * @param fileId optional Drive file id; when omitted the project's stored source file is used
     *               ({@code DELETE_IMPORTED} needs none)
     * @return the id of the created job
     * @throws ForemenApiException a coded {@code error.gdriveImportAction.*} / {@code error.gdriveImport.*}
     *                             refusal; nothing is created
     */
    @Transactional
    public Long start(Long userId, Long projectId, GdriveImportMode mode, List<GdriveImportSectionCode> sections,
                      String fileId) {
        if (mode == null || !ACTIONS.contains(mode)) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, GdriveImportActionErrors.INVALID_ACTION);
        }
        List<GdriveImportSectionCode> targets = normalize(sections);
        if (projectDao.findById(projectId).isEmpty()) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, GdriveImportActionErrors.PROJECT_NOT_FOUND);
        }
        if (jobDao.findActiveByProjectId(projectId).isPresent()) {
            throw new ForemenApiException(HttpStatus.CONFLICT, GdriveImportErrors.ALREADY_RUNNING);
        }

        Map<GdriveImportSectionCode, GdriveImportMode> effective = new LinkedHashMap<>();
        for (GdriveImportSectionCode section : targets) {
            effective.put(section, checkSection(projectId, mode, section));
        }

        String explicitId = fileId == null || fileId.isBlank() ? null : fileId.trim();
        String resolvedId;
        String resolvedName;
        if (explicitId != null) {
            if (mode == GdriveImportMode.DELETE_IMPORTED) {
                resolvedId = explicitId;
                resolvedName = null;
            } else {
                DriveFileMeta meta = checkReadable(explicitId);
                resolvedId = explicitId;
                resolvedName = truncate(meta.name(), 512);
            }
        } else if (mode == GdriveImportMode.DELETE_IMPORTED) {
            resolvedId = storedFileId(projectId);
            resolvedName = null;
        } else {
            resolvedId = storedFileId(projectId);
            if (resolvedId == null) {
                throw new ForemenApiException(HttpStatus.CONFLICT, GdriveImportActionErrors.NO_SOURCE_FILE);
            }
            resolvedName = storedFileName(projectId);
        }

        GdriveImportJobEntity job = new GdriveImportJobEntity();
        job.setProjectId(projectId);
        job.setCreatedById(userId);
        job.setFileId(resolvedId == null ? "" : resolvedId);
        job.setFileName(resolvedName);
        job.setStatus(GdriveImportStatus.QUEUED);
        job.setEffectiveMode(mode);
        job.setImportReferenceDate(LocalDate.now(zone));
        job.setTargetSections(targets.stream().map(Enum::name).toArray(String[]::new));
        try {
            job = jobDao.save(job);
            entityManager.flush();
        } catch (DataIntegrityViolationException e) {
            // The partial unique index lost a race with a concurrent start.
            throw new ForemenApiException(HttpStatus.CONFLICT, GdriveImportErrors.ALREADY_RUNNING);
        }
        for (GdriveImportSectionCode code : targets) {
            GdriveImportSectionEntity row = new GdriveImportSectionEntity();
            row.setJobId(job.getId());
            row.setCode(code.name());
            GdriveImportMode eff = effective.get(code);
            if (eff != mode) {
                row.setModeOverride(eff.name());
            }
            sectionDao.save(row);
        }
        if (explicitId != null) {
            projectDao.updateSourceFile(projectId, explicitId,
                    resolvedName != null ? resolvedName : storedNameIfSameFile(projectId, explicitId));
        }
        Long jobId = job.getId();
        afterCommit(() -> dispatch(jobId));
        return jobId;
    }

    /**
     * Read-only variant of the per-section checks of {@link #start} (FOR-05-04c task 12.6, Requirement 18.2):
     * returns the section's effective mode or throws the same coded refusal; nothing is persisted.
     */
    GdriveImportMode evaluateSection(Long projectId, GdriveImportMode mode, GdriveImportSectionCode section) {
        return checkSection(projectId, mode, section);
    }

    /** {@code true} when an import job is queued or running for the project. */
    boolean hasActiveJob(Long projectId) {
        return jobDao.findActiveByProjectId(projectId).isPresent();
    }

    /** Throws the coded 400/404 of {@link #start} for an unusable action, section list or project. */
    List<GdriveImportSectionCode> validateRequest(Long projectId, GdriveImportMode mode,
                                                  List<GdriveImportSectionCode> sections) {
        if (mode == null || !ACTIONS.contains(mode)) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, GdriveImportActionErrors.INVALID_ACTION);
        }
        List<GdriveImportSectionCode> targets = normalize(sections);
        if (projectDao.findById(projectId).isEmpty()) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, GdriveImportActionErrors.PROJECT_NOT_FOUND);
        }
        return targets;
    }

    /** Rejects {@code PROJECT}/empty, drops duplicates and returns the codes in graph order. */
    private static List<GdriveImportSectionCode> normalize(List<GdriveImportSectionCode> sections) {
        // contains(null) throws NPE on immutable lists (List.of), so test null elements with a stream
        if (sections == null || sections.isEmpty() || sections.stream().anyMatch(c -> c == null)
                || sections.stream().anyMatch(c -> c == GdriveImportSectionCode.PROJECT)) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, GdriveImportActionErrors.INVALID_SECTIONS);
        }
        Set<GdriveImportSectionCode> wanted = EnumSet.copyOf(sections);
        List<GdriveImportSectionCode> ordered = new ArrayList<>();
        for (GdriveImportSectionCode code : GdriveImportSectionCode.ordered()) {
            if (wanted.contains(code)) {
                ordered.add(code);
            }
        }
        return ordered;
    }

    /** Design C2 steps 2-6 for one section; returns the section's effective mode or throws. */
    private GdriveImportMode checkSection(Long projectId, GdriveImportMode mode, GdriveImportSectionCode section) {
        refuseIf(guard.checkDraftProject(projectId, mode, section), section);
        Verdict offer = guard.checkOfferApproved(projectId, mode, section);
        refuseIf(offer, section);
        GdriveImportMode effective = offer.effectiveMode() == null ? mode : offer.effectiveMode();

        refuseIf(guard.checkDependents(projectId, effective, section), section);
        refuseIf(guard.checkUpstream(projectId, effective, section), section);

        if (effective == GdriveImportMode.IMPORT_ONLY && probe.hasUneditedImportedRows(projectId, section)) {
            throw refusal(GdriveImportActionErrors.ALREADY_IMPORTED, section, List.of());
        }
        if (effective == GdriveImportMode.IMPORT_AND_ADD && section == GdriveImportSectionCode.OFFER) {
            throw refusal(GdriveImportActionErrors.OFFER_ADD_NOT_ALLOWED, section, List.of());
        }
        return effective;
    }

    private static void refuseIf(Verdict verdict, GdriveImportSectionCode section) {
        if (verdict.refused()) {
            throw refusal(verdict.errorCode(), section, verdict.sections());
        }
    }

    private static ForemenApiException refusal(String code, GdriveImportSectionCode section,
                                               List<GdriveImportSectionCode> related) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("section", section.name());
        if (!related.isEmpty()) {
            params.put("sections", related.stream().map(Enum::name).toList());
        }
        return new ForemenApiException(HttpStatus.CONFLICT, code).withParams(params);
    }

    private DriveFileMeta checkReadable(String fileId) {
        DriveFileMeta meta = driveClient.metadata(fileId);
        if (meta == null || meta.isFolder() || !(meta.isGoogleSheet() || meta.isXlsx())) {
            throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, "error.gdrive.notWorkbook");
        }
        return meta;
    }

    private String storedFileId(Long projectId) {
        return stored(projectId, 0);
    }

    private String storedFileName(Long projectId) {
        return stored(projectId, 1);
    }

    private String stored(Long projectId, int index) {
        List<Object[]> rows = projectDao.findSourceFile(projectId);
        if (rows == null || rows.isEmpty()) {
            return null;
        }
        Object value = rows.get(0)[index];
        return value == null || value.toString().isBlank() ? null : value.toString();
    }

    /** A {@code DELETE_IMPORTED} request with an explicit id keeps the stored name only for the same file. */
    private String storedNameIfSameFile(Long projectId, String fileId) {
        return fileId.equals(storedFileId(projectId)) ? storedFileName(projectId) : null;
    }

    private void dispatch(Long jobId) {
        try {
            GdriveImportDispatcher d = dispatcher.getIfAvailable();
            if (d == null) {
                log.info("Gdrive section action {}: no dispatcher registered, job stays QUEUED", jobId);
                return;
            }
            d.dispatch(jobId);
        } catch (RuntimeException e) {
            log.warn("Gdrive section action {}: dispatch failed: {}", jobId, e.getMessage());
            terminator.fail(jobId, GdriveImportErrors.INTERRUPTED);
        }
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

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
