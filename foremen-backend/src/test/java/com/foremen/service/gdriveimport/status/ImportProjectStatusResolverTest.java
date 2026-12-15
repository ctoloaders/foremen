package com.foremen.service.gdriveimport.status;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.GdriveImportMode;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectStatus;

/** FOR-05-04c task 22.3 (design H2, Requirements 27.9, 28.8) - the status an import job treats the project as. */
class ImportProjectStatusResolverTest {

    private final GdriveImportJobDao jobDao = mock(GdriveImportJobDao.class);
    private final ProjectDao projectDao = mock(ProjectDao.class);
    private final ImportProjectStatusResolver resolver = new ImportProjectStatusResolver(jobDao, projectDao);

    private void job(GdriveImportMode mode, String stored) {
        GdriveImportJobEntity job = new GdriveImportJobEntity();
        job.setProjectId(5L);
        job.setEffectiveMode(mode);
        job.setImportProjectStatus(stored);
        when(jobDao.findById(9L)).thenReturn(Optional.of(job));
    }

    private void projectIs(ProjectStatus status) {
        ProjectEntity p = new ProjectEntity();
        p.setStatus(status);
        when(projectDao.findById(5L)).thenReturn(Optional.of(p));
    }

    @Test
    void initialImportReadsTheStoredValue() {
        job(GdriveImportMode.INITIAL_IMPORT, "DRAFT");
        assertThat(resolver.forJob(9L)).isEqualTo(ImportProjectStatus.DRAFT);
        job(GdriveImportMode.INITIAL_IMPORT, "ACTIVE");
        assertThat(resolver.forJob(9L)).isEqualTo(ImportProjectStatus.ACTIVE);
    }

    @Test
    void legacyJobWithNullStatusReadsActive() {
        job(null, null);
        assertThat(resolver.forJob(9L)).isEqualTo(ImportProjectStatus.ACTIVE);
    }

    @Test
    void missingJobReadsActive() {
        when(jobDao.findById(1L)).thenReturn(Optional.empty());
        assertThat(resolver.forJob(1L)).isEqualTo(ImportProjectStatus.ACTIVE);
    }

    @Test
    void actionJobDerivesTheStatusFromTheProjectNotFromTheStoredValue() {
        job(GdriveImportMode.IMPORT_ONLY, "DRAFT");
        for (ProjectStatus s : ProjectStatus.values()) {
            projectIs(s);
            ImportProjectStatus expected = s == ProjectStatus.ACTIVE || s == ProjectStatus.ON_HOLD
                    || s == ProjectStatus.COMPLETED ? ImportProjectStatus.ACTIVE : ImportProjectStatus.DRAFT;
            assertThat(resolver.forJob(9L)).as(s.name()).isEqualTo(expected);
        }
    }
}
