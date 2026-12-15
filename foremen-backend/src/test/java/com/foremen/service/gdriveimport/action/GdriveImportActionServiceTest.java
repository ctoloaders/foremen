package com.foremen.service.gdriveimport.action;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;

import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.GdriveImportSectionDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.GdriveImportMode;
import com.foremen.dao.model.GdriveImportSectionEntity;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.gdriveimport.DriveClient;
import com.foremen.service.gdriveimport.DriveFileMeta;
import com.foremen.service.gdriveimport.GdriveImportDispatcher;
import com.foremen.service.gdriveimport.GdriveImportErrors;
import com.foremen.service.gdriveimport.GdriveImportJobTerminator;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.action.SectionActionRules.Verdict;

import jakarta.persistence.EntityManager;

/**
 * FOR-05-04c task 12.5 - refusal paths of {@link GdriveImportActionService#start} create nothing
 * (Requirement 10.3) and {@code DELETE_IMPORTED} needs no source file (Requirement 11.4).
 */
@SuppressWarnings("unchecked")
class GdriveImportActionServiceTest {

    private static final Long USER = 7L;
    private static final Long PROJECT = 42L;

    private DriveClient driveClient;
    private ProjectDao projectDao;
    private GdriveImportJobDao jobDao;
    private GdriveImportSectionDao sectionDao;
    private SectionActionGuard guard;
    private ImportedDataProbe probe;
    private GdriveImportDispatcher dispatcher;
    private GdriveImportActionService service;

    @BeforeEach
    void setUp() {
        driveClient = mock(DriveClient.class);
        projectDao = mock(ProjectDao.class);
        jobDao = mock(GdriveImportJobDao.class);
        sectionDao = mock(GdriveImportSectionDao.class);
        guard = mock(SectionActionGuard.class);
        probe = mock(ImportedDataProbe.class);
        dispatcher = mock(GdriveImportDispatcher.class);
        ObjectProvider<GdriveImportDispatcher> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(dispatcher);
        service = new GdriveImportActionService(driveClient, projectDao, jobDao, sectionDao, guard, probe,
                mock(GdriveImportJobTerminator.class), provider, mock(EntityManager.class));

        when(projectDao.findById(PROJECT)).thenReturn(Optional.of(mock(ProjectEntity.class)));
        when(jobDao.findActiveByProjectId(PROJECT)).thenReturn(Optional.empty());
        when(projectDao.findSourceFile(PROJECT)).thenReturn(List.<Object[]>of(new Object[] {"stored-id", "stored.xlsx"}));
        when(guard.checkDraftProject(anyLong(), any(), any())).thenAnswer(i -> Verdict.ok(i.getArgument(1)));
        when(guard.checkOfferApproved(anyLong(), any(), any()))
                .thenAnswer(i -> Verdict.ok(i.getArgument(1)));
        when(guard.checkDependents(anyLong(), any(), any())).thenAnswer(i -> Verdict.ok(i.getArgument(1)));
        when(guard.checkUpstream(anyLong(), any(), any())).thenAnswer(i -> Verdict.ok(i.getArgument(1)));
        when(jobDao.save(any(GdriveImportJobEntity.class))).thenAnswer(i -> {
            GdriveImportJobEntity job = i.getArgument(0);
            job.setId(100L);
            return job;
        });
    }

    private void assertRefused(HttpStatus status, String code, Runnable call) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(ForemenApiException.class, e -> {
            assertThat(e.getStatus()).isEqualTo(status);
            assertThat(e.getMessageCode()).isEqualTo(code);
        });
        verify(jobDao, never()).save(any());
        verify(sectionDao, never()).save(any());
        verify(projectDao, never()).updateSourceFile(anyLong(), any(), any());
        verify(dispatcher, never()).dispatch(anyLong());
    }

    private Runnable start(GdriveImportMode mode, List<GdriveImportSectionCode> sections, String fileId) {
        return () -> service.start(USER, PROJECT, mode, sections, fileId);
    }

    @Test
    void missingOrNonActionModeIsInvalidAction() {
        List<GdriveImportSectionCode> s = List.of(GdriveImportSectionCode.ROOMS);
        assertRefused(HttpStatus.BAD_REQUEST, GdriveImportActionErrors.INVALID_ACTION, start(null, s, null));
        assertRefused(HttpStatus.BAD_REQUEST, GdriveImportActionErrors.INVALID_ACTION,
                start(GdriveImportMode.INITIAL_IMPORT, s, null));
    }

    @Test
    void emptyNullOrProjectSectionsAreInvalidSections() {
        assertRefused(HttpStatus.BAD_REQUEST, GdriveImportActionErrors.INVALID_SECTIONS,
                start(GdriveImportMode.IMPORT_AND_ADD, List.of(), null));
        assertRefused(HttpStatus.BAD_REQUEST, GdriveImportActionErrors.INVALID_SECTIONS,
                start(GdriveImportMode.IMPORT_AND_ADD, null, null));
        assertRefused(HttpStatus.BAD_REQUEST, GdriveImportActionErrors.INVALID_SECTIONS,
                start(GdriveImportMode.IMPORT_AND_ADD,
                        List.of(GdriveImportSectionCode.ROOMS, GdriveImportSectionCode.PROJECT), null));
    }

    @Test
    void unknownProjectIsNotFound() {
        when(projectDao.findById(PROJECT)).thenReturn(Optional.empty());
        assertRefused(HttpStatus.NOT_FOUND, GdriveImportActionErrors.PROJECT_NOT_FOUND,
                start(GdriveImportMode.IMPORT_AND_ADD, List.of(GdriveImportSectionCode.ROOMS), null));
    }

    @Test
    void activeJobIsAlreadyRunning() {
        when(jobDao.findActiveByProjectId(PROJECT)).thenReturn(Optional.of(new GdriveImportJobEntity()));
        assertRefused(HttpStatus.CONFLICT, GdriveImportErrors.ALREADY_RUNNING,
                start(GdriveImportMode.IMPORT_AND_ADD, List.of(GdriveImportSectionCode.ROOMS), null));
    }

    @Test
    void guardRefusalsCarryTheirCodeAndSectionParams() {
        GdriveImportMode mode = GdriveImportMode.IMPORT_AND_REPLACE;
        GdriveImportSectionCode s = GdriveImportSectionCode.ESTIMATE;
        when(guard.checkOfferApproved(PROJECT, mode, s))
                .thenReturn(Verdict.refuse(SectionActionRules.OFFER_APPROVED, mode, List.of()));
        assertRefused(HttpStatus.CONFLICT, SectionActionRules.OFFER_APPROVED, start(mode, List.of(s), null));

        when(guard.checkOfferApproved(PROJECT, mode, s)).thenReturn(Verdict.ok(mode));
        when(guard.checkDependents(PROJECT, mode, s)).thenReturn(Verdict.refuse(
                SectionActionRules.BLOCKED_BY_DEPENDENTS, mode, List.of(GdriveImportSectionCode.OFFER)));
        assertThatThrownBy(start(mode, List.of(s), null)::run).isInstanceOfSatisfying(ForemenApiException.class,
                e -> {
                    assertThat(e.getMessageCode()).isEqualTo(SectionActionRules.BLOCKED_BY_DEPENDENTS);
                    assertThat(e.getParams()).containsEntry("section", "ESTIMATE")
                            .containsEntry("sections", List.of("OFFER"));
                });

        when(guard.checkDependents(PROJECT, mode, s)).thenReturn(Verdict.ok(mode));
        GdriveImportMode add = GdriveImportMode.IMPORT_AND_ADD;
        when(guard.checkUpstream(PROJECT, add, s)).thenReturn(Verdict.refuse(
                SectionActionRules.UPSTREAM_MISSING, add, List.of(GdriveImportSectionCode.ROOMS)));
        assertRefused(HttpStatus.CONFLICT, SectionActionRules.UPSTREAM_MISSING, start(add, List.of(s), null));
    }

    @Test
    void importOnlyOnAlreadyImportedSectionIsRefused() {
        when(probe.hasUneditedImportedRows(PROJECT, GdriveImportSectionCode.ROOMS)).thenReturn(true);
        assertRefused(HttpStatus.CONFLICT, GdriveImportActionErrors.ALREADY_IMPORTED,
                start(GdriveImportMode.IMPORT_ONLY, List.of(GdriveImportSectionCode.ROOMS), null));
    }

    @Test
    void importAndAddOnOfferIsRefused() {
        assertRefused(HttpStatus.CONFLICT, GdriveImportActionErrors.OFFER_ADD_NOT_ALLOWED,
                start(GdriveImportMode.IMPORT_AND_ADD, List.of(GdriveImportSectionCode.OFFER), null));
    }

    @Test
    void missingStoredSourceFileIsRefusedForImports() {
        when(projectDao.findSourceFile(PROJECT)).thenReturn(List.of());
        assertRefused(HttpStatus.CONFLICT, GdriveImportActionErrors.NO_SOURCE_FILE,
                start(GdriveImportMode.IMPORT_AND_ADD, List.of(GdriveImportSectionCode.ROOMS), null));
    }

    @Test
    void unreadableExplicitFileIsRefused() {
        when(driveClient.metadata("folder-id")).thenReturn(new DriveFileMeta("folder-id", "dir",
                DriveFileMeta.MIME_FOLDER, null, null, null));
        assertRefused(HttpStatus.UNPROCESSABLE_ENTITY, "error.gdrive.notWorkbook",
                start(GdriveImportMode.IMPORT_AND_ADD, List.of(GdriveImportSectionCode.ROOMS), "folder-id"));
    }

    @Test
    void multiSectionRequestIsRefusedWholeWhenOneSectionIsRefusedAlone() {
        GdriveImportMode mode = GdriveImportMode.IMPORT_AND_ADD;
        GdriveImportSectionCode bad = GdriveImportSectionCode.TEAM;
        when(guard.checkUpstream(PROJECT, mode, bad)).thenReturn(Verdict.refuse(
                SectionActionRules.UPSTREAM_MISSING, mode, List.of(GdriveImportSectionCode.PROJECT)));

        // The section is refused on its own ...
        assertRefused(HttpStatus.CONFLICT, SectionActionRules.UPSTREAM_MISSING, start(mode, List.of(bad), null));
        // ... and, whatever else is named alongside it (and in whatever order), the whole request is refused.
        assertRefused(HttpStatus.CONFLICT, SectionActionRules.UPSTREAM_MISSING,
                start(mode, List.of(bad, GdriveImportSectionCode.ROOMS, GdriveImportSectionCode.MATERIALS), null));
        assertRefused(HttpStatus.CONFLICT, SectionActionRules.UPSTREAM_MISSING,
                start(mode, List.of(GdriveImportSectionCode.MATERIALS, GdriveImportSectionCode.ROOMS, bad), null));
    }

    @Test
    void deleteImportedWithoutFileIdAndWithoutStoredSourceFileStillSucceeds() {
        when(projectDao.findSourceFile(PROJECT)).thenReturn(List.of());

        Long id = service.start(USER, PROJECT, GdriveImportMode.DELETE_IMPORTED,
                List.of(GdriveImportSectionCode.ROOMS), null);

        assertThat(id).isEqualTo(100L);
        verify(jobDao).save(any(GdriveImportJobEntity.class));
        verify(sectionDao).save(any(GdriveImportSectionEntity.class));
        verify(driveClient, never()).metadata(any());
        verify(projectDao, never()).updateSourceFile(anyLong(), any(), any());
        verify(dispatcher).dispatch(eq(100L));
    }

    @Test
    void successCreatesOneSectionRowPerNamedSection() {
        when(driveClient.metadata("new-id")).thenReturn(new DriveFileMeta("new-id", "new.xlsx",
                DriveFileMeta.MIME_XLSX, null, null, 1L));

        service.start(USER, PROJECT, GdriveImportMode.IMPORT_AND_ADD,
                List.of(GdriveImportSectionCode.TEAM, GdriveImportSectionCode.ROOMS), "new-id");

        verify(jobDao).save(any(GdriveImportJobEntity.class));
        verify(sectionDao, org.mockito.Mockito.times(2)).save(any(GdriveImportSectionEntity.class));
        verify(projectDao).updateSourceFile(PROJECT, "new-id", "new.xlsx");
    }
    @Test
    void actionJobStoresTheReferenceDateAndNoStatusOverride() {
        when(driveClient.metadata("new-id")).thenReturn(new DriveFileMeta("new-id", "new.xlsx",
                DriveFileMeta.MIME_XLSX, null, null, 1L));
        service.start(USER, PROJECT, GdriveImportMode.IMPORT_ONLY, List.of(GdriveImportSectionCode.ROOMS), "new-id");
        org.mockito.ArgumentCaptor<GdriveImportJobEntity> captor =
                org.mockito.ArgumentCaptor.forClass(GdriveImportJobEntity.class);
        verify(jobDao).save(captor.capture());
        assertThat(captor.getValue().getImportReferenceDate()).isNotNull();
        assertThat(captor.getValue().getImportProjectStatus()).isNull();
    }
}
