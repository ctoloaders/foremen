package com.foremen.service.gdriveimport;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.controller.model.CreateProjectRequest;
import com.foremen.dao.DecisionDao;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.GdriveImportSectionDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.model.DecisionEntity;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.GdriveImportSectionEntity;
import com.foremen.dao.model.GdriveImportStatus;
import com.foremen.dao.model.ProjectStatus;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.ProjectService;
import com.foremen.service.gdriveimport.status.ImportProjectStatus;
import com.foremen.service.gdriveimport.status.ProjectStatusDetector;

import lombok.extern.slf4j.Slf4j;

/**
 * FOR-05-04b (Requirements 3.1 to 3.6, 18.4; design B1, B6) — start, current and cancel of a Google Drive
 * project import.
 *
 * <p><b>Start</b> is synchronous: the workbook is checked for readability first (nothing is created when
 * Drive refuses), then the project ({@code DRAFT}), the job ({@code QUEUED}) and one {@code WAITING}
 * section row per section are created in one transaction. The project is locked from that commit until the
 * job is terminal ({@link GdriveImportLockGuard}). After the commit the {@link GdriveImportDispatcher}
 * (coordinator, task 4.1a) is called.
 */
@Slf4j
@Service
public class GdriveImportService {

    private static final int MAX_NAME = 255;
    private static final int MAX_ADDRESS = 500;

    private final DriveClient driveClient;
    private final ProjectService projectService;
    private final ProjectDao projectDao;
    private final GdriveImportJobDao jobDao;
    private final GdriveImportSectionDao sectionDao;
    private final GdriveImportJobTerminator terminator;
    private final ObjectProvider<GdriveImportDispatcher> dispatcher;
    private final DecisionDao decisionDao;
    private final ZoneId zone;

    /** Uses the default reference-date zone {@code Europe/Warsaw}. */
    public GdriveImportService(DriveClient driveClient, ProjectService projectService, ProjectDao projectDao,
                               GdriveImportJobDao jobDao, GdriveImportSectionDao sectionDao,
                               GdriveImportJobTerminator terminator,
                               ObjectProvider<GdriveImportDispatcher> dispatcher) {
        this(driveClient, projectService, projectDao, jobDao, sectionDao, terminator, dispatcher, null, null);
    }

    @Autowired
    public GdriveImportService(DriveClient driveClient, ProjectService projectService, ProjectDao projectDao,
                               GdriveImportJobDao jobDao, GdriveImportSectionDao sectionDao,
                               GdriveImportJobTerminator terminator,
                               ObjectProvider<GdriveImportDispatcher> dispatcher,
                               GdriveImportProperties properties, DecisionDao decisionDao) {
        String zoneId = properties == null ? null : properties.zone();
        this.zone = ZoneId.of(zoneId == null || zoneId.isBlank() ? GdriveImportProperties.DEFAULT_ZONE : zoneId);
        this.driveClient = driveClient;
        this.projectService = projectService;
        this.projectDao = projectDao;
        this.jobDao = jobDao;
        this.sectionDao = sectionDao;
        this.terminator = terminator;
        this.dispatcher = dispatcher;
        this.decisionDao = decisionDao;
    }

    /** Result of {@link #start}. */
    public record StartResult(Long projectId, Long jobId) {
    }

    /**
     * A job with its section rows and decisions (FOR-05-04c, Requirement 25.1), for the DTO mapping of
     * task 4.13.
     */
    public record JobSnapshot(GdriveImportJobEntity job, List<GdriveImportSectionEntity> sections,
                              List<DecisionEntity> decisions) {

        public JobSnapshot {
            decisions = decisions == null ? List.of() : decisions;
        }

        public JobSnapshot(GdriveImportJobEntity job, List<GdriveImportSectionEntity> sections) {
            this(job, sections, List.of());
        }
    }

    /**
     * Starts an import: early Drive check, then project + job + section rows in one transaction.
     *
     * @param userId      the caller, stored as the job's author
     * @param fileId      Drive file id of the workbook
     * @param projectName optional name entered by the user
     * @param address     optional address entered by the user
     * @throws ForemenApiException {@code error.gdrive.*} when the file is not readable (nothing is
     *                             created), 400 {@code error.gdriveImport.fileRequired} without a file id
     */
    @Transactional
    public StartResult start(Long userId, String fileId, String projectName, String address) {
        return start(userId, fileId, projectName, address, null);
    }

    /**
     * As {@link #start(Long, String, String, String)} with the user's project status choice (Requirement 27.2).
     *
     * @param projectStatus {@code AUTO} or {@code null} (the {@code PROJECT} section detects the status),
     *                      {@code DRAFT} or {@code ACTIVE} (stored as the user's override)
     * @throws ForemenApiException 400 {@code error.gdriveImport.invalidProjectStatus} for any other value
     */
    @Transactional
    public StartResult start(Long userId, String fileId, String projectName, String address,
                             String projectStatus) {
        ImportProjectStatus override = parseOverride(projectStatus);
        if (fileId == null || fileId.isBlank()) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, "error.gdriveImport.fileRequired");
        }
        String id = fileId.trim();
        DriveFileMeta meta = checkReadable(id);

        String name = firstNonBlank(projectName, stem(meta.name()), "Import");
        var created = projectService.createProject(new CreateProjectRequest(truncate(name, MAX_NAME),
                blankToNull(truncate(address, MAX_ADDRESS)), null, null, null, null, null, null, null,
                ProjectStatus.DRAFT, null, null, null));
        Long projectId = created.id();
        // FOR-05-04c (Requirement 11.1): remember the source workbook for later section actions.
        projectDao.updateSourceFile(projectId, id, truncate(meta.name(), 512));

        GdriveImportJobEntity job = new GdriveImportJobEntity();
        job.setProjectId(projectId);
        job.setCreatedById(userId);
        job.setFileId(id);
        job.setFileName(truncate(meta.name(), 512));
        job.setStatus(GdriveImportStatus.QUEUED);
        job.setImportReferenceDate(LocalDate.now(zone));
        if (override != null) {
            job.setImportProjectStatus(override.name());
            job.setProjectStatusSource(ProjectStatusDetector.Source.USER.name());
        }
        job = jobDao.save(job);
        for (GdriveImportSectionCode code : GdriveImportSectionCode.ordered()) {
            GdriveImportSectionEntity section = new GdriveImportSectionEntity();
            section.setJobId(job.getId());
            section.setCode(code.name());
            sectionDao.save(section);
        }
        Long jobId = job.getId();
        afterCommit(() -> dispatch(jobId));
        return new StartResult(projectId, jobId);
    }

    private static ImportProjectStatus parseOverride(String value) {
        if (value == null || value.isBlank() || "AUTO".equalsIgnoreCase(value.trim())) {
            return null;
        }
        try {
            return ImportProjectStatus.valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, "error.gdriveImport.invalidProjectStatus");
        }
    }

    /** The project's latest job with its sections (any status), or empty when the project has none. */
    @Transactional(readOnly = true)
    public Optional<JobSnapshot> current(Long projectId) {
        return jobDao.findFirstByProjectIdOrderByIdDesc(projectId)
                .map(job -> new JobSnapshot(job, sectionDao.findByJobIdOrderByIdAsc(job.getId()),
                        decisionDao == null ? List.of() : decisionDao.findByJobIdOrderByIdAsc(job.getId())));
    }

    /**
     * Cancels the project's active job: sets the flag, skips waiting sections and ends the job when no
     * section is running; running sections stop at the next unit and end the job themselves.
     *
     * @throws ForemenApiException 404 {@code error.gdriveImport.notFound} without a job, 409
     *                             {@code error.gdriveImport.notActive} when the job is terminal
     */
    public void cancel(Long projectId) {
        GdriveImportJobEntity job = jobDao.findFirstByProjectIdOrderByIdDesc(projectId)
                .orElseThrow(() -> new ForemenApiException(HttpStatus.NOT_FOUND, GdriveImportErrors.NOT_FOUND));
        if (job.getStatus().isTerminal()) {
            throw new ForemenApiException(HttpStatus.CONFLICT, GdriveImportErrors.NOT_ACTIVE);
        }
        terminator.cancel(job.getId());
    }

    private DriveFileMeta checkReadable(String fileId) {
        DriveFileMeta meta = driveClient.metadata(fileId);
        if (meta == null || meta.isFolder() || !(meta.isGoogleSheet() || meta.isXlsx())) {
            throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, "error.gdrive.notWorkbook");
        }
        return meta;
    }

    private void dispatch(Long jobId) {
        try {
            GdriveImportDispatcher d = dispatcher.getIfAvailable();
            if (d == null) {
                log.info("Gdrive import {}: no dispatcher registered, job stays QUEUED", jobId);
                return;
            }
            d.dispatch(jobId);
        } catch (RuntimeException e) {
            // A rejected submit must not leave the project locked forever.
            log.warn("Gdrive import {}: dispatch failed: {}", jobId, e.getMessage());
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

    static String stem(String fileName) {
        if (fileName == null) {
            return null;
        }
        int dot = fileName.lastIndexOf('.');
        String s = dot > 0 ? fileName.substring(0, dot) : fileName;
        return s.trim();
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return null;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
