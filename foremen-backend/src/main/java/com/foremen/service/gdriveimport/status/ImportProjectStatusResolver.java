package com.foremen.service.gdriveimport.status;

import java.util.Optional;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.GdriveImportMode;
import com.foremen.dao.model.ProjectStatus;

/**
 * FOR-05-04c (design H2, A21; Requirements 27.9, 28) - the status an import job treats the project as.
 * An initial import reads the stored {@code import_project_status} (a {@code NULL} value, from a job created
 * before this increment, reads as {@code ACTIVE}). Any other mode derives the status from the project's current
 * {@link ProjectStatus}: {@code ACTIVE}, {@code ON_HOLD} and {@code COMPLETED} give {@code ACTIVE}, every other
 * value gives {@code DRAFT}. An action job never changes the status of the project.
 */
@Component
public class ImportProjectStatusResolver {

    private final GdriveImportJobDao jobDao;
    private final ProjectDao projectDao;

    public ImportProjectStatusResolver(GdriveImportJobDao jobDao, ProjectDao projectDao) {
        this.jobDao = jobDao;
        this.projectDao = projectDao;
    }

    /** The import status of the job; a missing job reads as {@code ACTIVE} (the earlier behaviour). */
    @Transactional(readOnly = true)
    public ImportProjectStatus forJob(Long jobId) {
        return jobDao.findById(jobId).map(this::forJob).orElse(ImportProjectStatus.ACTIVE);
    }

    /** The import status of the loaded job. */
    @Transactional(readOnly = true)
    public ImportProjectStatus forJob(GdriveImportJobEntity job) {
        if (job.effectiveMode() == GdriveImportMode.INITIAL_IMPORT) {
            return fromStored(job.getImportProjectStatus());
        }
        Optional<ProjectStatus> current = projectDao.findById(job.getProjectId()).map(p -> p.getStatus());
        return current.map(ImportProjectStatusResolver::fromProjectStatus).orElse(ImportProjectStatus.DRAFT);
    }

    /** Maps the current project status (Requirement 27.9). */
    public static ImportProjectStatus fromProjectStatus(ProjectStatus status) {
        return switch (status) {
            case ACTIVE, ON_HOLD, COMPLETED -> ImportProjectStatus.ACTIVE;
            default -> ImportProjectStatus.DRAFT;
        };
    }

    /** A stored value; {@code null}, blank or unknown reads as {@code ACTIVE}. */
    public static ImportProjectStatus fromStored(String value) {
        if (value == null || value.isBlank()) {
            return ImportProjectStatus.ACTIVE;
        }
        try {
            return ImportProjectStatus.valueOf(value.trim());
        } catch (IllegalArgumentException e) {
            return ImportProjectStatus.ACTIVE;
        }
    }
}
