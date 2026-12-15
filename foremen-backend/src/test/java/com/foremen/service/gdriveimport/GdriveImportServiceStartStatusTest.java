package com.foremen.service.gdriveimport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;

import com.foremen.controller.model.CreateProjectRequest;
import com.foremen.controller.model.ProjectCreateResponse;
import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.GdriveImportSectionDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.ProjectService;

/** FOR-05-04c task 22.3 (Requirements 27.2, 27.7) - the start request stores the status choice and the reference date. */
@SuppressWarnings("unchecked")
class GdriveImportServiceStartStatusTest {

    private GdriveImportJobDao jobDao;
    private GdriveImportService service;

    @BeforeEach
    void setUp() {
        DriveClient drive = mock(DriveClient.class);
        when(drive.metadata("f")).thenReturn(
                new DriveFileMeta("f", "w.xlsx", DriveFileMeta.MIME_XLSX, null, null, 1L));
        ProjectService projects = mock(ProjectService.class);
        ProjectCreateResponse created = mock(ProjectCreateResponse.class);
        when(created.id()).thenReturn(5L);
        when(projects.createProject(any(CreateProjectRequest.class))).thenReturn(created);
        jobDao = mock(GdriveImportJobDao.class);
        when(jobDao.save(any(GdriveImportJobEntity.class))).thenAnswer(i -> {
            GdriveImportJobEntity j = i.getArgument(0);
            j.setId(77L);
            return j;
        });
        service = new GdriveImportService(drive, projects, mock(ProjectDao.class), jobDao,
                mock(GdriveImportSectionDao.class), mock(GdriveImportJobTerminator.class),
                mock(ObjectProvider.class));
    }

    private GdriveImportJobEntity started(String projectStatus) {
        service.start(1L, "f", null, null, projectStatus);
        ArgumentCaptor<GdriveImportJobEntity> c = ArgumentCaptor.forClass(GdriveImportJobEntity.class);
        verify(jobDao).save(c.capture());
        return c.getValue();
    }

    @Test
    void userChoiceIsStoredAsOverrideWithSourceUser() {
        GdriveImportJobEntity job = started("draft");
        assertThat(job.getImportProjectStatus()).isEqualTo("DRAFT");
        assertThat(job.getProjectStatusSource()).isEqualTo("USER");
        assertThat(job.getImportReferenceDate()).isNotNull();
    }

    @Test
    void autoStoresNoStatusButTheReferenceDate() {
        GdriveImportJobEntity job = started("AUTO");
        assertThat(job.getImportProjectStatus()).isNull();
        assertThat(job.getProjectStatusSource()).isNull();
        assertThat(job.getImportReferenceDate()).isNotNull();
    }

    @Test
    void unknownValueIsRefusedBeforeAnythingIsCreated() {
        assertThatThrownBy(() -> service.start(1L, "f", null, null, "COMPLETED"))
                .isInstanceOfSatisfying(ForemenApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getMessageCode()).isEqualTo("error.gdriveImport.invalidProjectStatus");
                });
        verify(jobDao, never()).save(any());
    }
}
