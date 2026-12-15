package com.foremen.service.gdriveimport.writer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.ProjectMemberDao;
import com.foremen.dao.RoleDao;
import com.foremen.dao.UserDao;
import com.foremen.dao.WorkCategoryDao;
import com.foremen.dao.WorkItemDao;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.ProjectMemberEntity;
import com.foremen.dao.model.UserEntity;
import com.foremen.service.ProjectMemberService;
import com.foremen.service.UserService;
import com.foremen.service.gdriveimport.parse.ParseModel.Worker;
import com.foremen.service.gdriveimport.report.ImportReportBuilder;
import com.foremen.service.gdriveimport.section.DeletePlan;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionProgress;
import com.foremen.service.gdriveimport.section.UnitOutcome;

/** FOR-05-04c task 10.5 (Requirements 12.1, 13.2, 16.1, 17.2, 17.3) - delete and natural-key skip of the team writer. */
class TeamSectionWriterTest {

    private static final LocalDateTime FINISHED = LocalDateTime.of(2026, 1, 10, 12, 0);

    private final UserDao userDao = mock(UserDao.class);
    private final ProjectMemberDao memberDao = mock(ProjectMemberDao.class);
    private final ProjectMemberService memberService = mock(ProjectMemberService.class);
    private final GdriveImportJobDao jobDao = mock(GdriveImportJobDao.class);
    private final PlatformTransactionManager txm = mock(PlatformTransactionManager.class);
    private final TeamSectionWriter writer = new TeamSectionWriter(userDao, mock(RoleDao.class),
            mock(UserService.class), memberService, memberDao, mock(WorkItemDao.class),
            mock(WorkCategoryDao.class), jobDao, mock(EntityManager.class), txm);

    private final SectionContext ctx = new SectionContext(7L, 1L, 2L, null, null,
            new SectionProgress(s -> { }, 20), new ImportReportBuilder(), () -> false);

    TeamSectionWriterTest() {
        when(txm.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        GdriveImportJobEntity job = mock(GdriveImportJobEntity.class);
        when(job.getFinishedAt()).thenReturn(FINISHED);
        when(jobDao.findById(7L)).thenReturn(Optional.of(job));
    }

    private static UserEntity user(long id, boolean imported, LocalDateTime updated) {
        UserEntity u = new UserEntity();
        u.setId(id);
        u.setImported(imported);
        u.setUpdatedDate(updated);
        return u;
    }

    private static ProjectMemberEntity member(long id, UserEntity user, Long jobId, String section,
                                              LocalDateTime updated) {
        ProjectMemberEntity m = new ProjectMemberEntity();
        m.setId(id);
        m.setUser(user);
        m.setImportJobId(jobId);
        m.setImportSectionCode(section);
        m.setUpdatedDate(updated);
        return m;
    }

    @Test
    void deleteRemovesUneditedTaggedMembersKeepsEditedAndDropsImportedUser() {
        UserEntity imported = user(10, true, FINISHED.minusMinutes(1));
        UserEntity editedUser = user(11, true, FINISHED.minusMinutes(1));
        UserEntity other = user(12, true, FINISHED.minusMinutes(1));
        UserEntity manual = user(13, true, FINISHED.plusMinutes(3));
        UserEntity existing = user(14, false, FINISHED.minusMinutes(1));
        ProjectMemberEntity m1 = member(1, imported, 7L, "TEAM", FINISHED.minusMinutes(1));
        ProjectMemberEntity m2 = member(2, editedUser, 7L, "TEAM", FINISHED.plusMinutes(5));
        ProjectMemberEntity m3 = member(3, other, 7L, "TEAM", FINISHED.minusMinutes(1));
        ProjectMemberEntity m4 = member(4, manual, 7L, "TEAM", FINISHED.minusMinutes(1));
        ProjectMemberEntity m5 = member(5, existing, 7L, "TEAM", FINISHED.minusMinutes(1));
        ProjectMemberEntity untagged = member(6, user(15, false, null), null, null, FINISHED.minusDays(1));
        when(memberDao.findByProjectId(1L)).thenReturn(List.of(m1, m2, m3, m4, m5, untagged));
        when(memberDao.existsById(any())).thenReturn(true);
        when(userDao.findById(10L)).thenReturn(Optional.of(imported));
        when(userDao.findById(12L)).thenReturn(Optional.of(other));
        when(userDao.findById(13L)).thenReturn(Optional.of(manual));
        when(userDao.findById(14L)).thenReturn(Optional.of(existing));
        when(memberDao.findDistinctProjectIdsByUserIdOrderByProjectIdAsc(10L)).thenReturn(List.of());
        when(memberDao.findDistinctProjectIdsByUserIdOrderByProjectIdAsc(12L)).thenReturn(List.of(99L));
        when(memberDao.findDistinctProjectIdsByUserIdOrderByProjectIdAsc(13L)).thenReturn(List.of());
        when(memberDao.findDistinctProjectIdsByUserIdOrderByProjectIdAsc(14L)).thenReturn(List.of());

        DeletePlan plan = writer.delete(ctx);

        assertEquals(4, plan.toDelete());
        assertEquals(1, plan.kept());
        assertEquals(DeletePlan.EDITED_AFTER_IMPORT, plan.keptRecords().get(0).code());
        assertEquals(2L, plan.keptRecords().get(0).params().get("id"));
        for (int i = 0; i < plan.toDelete(); i++) {
            assertEquals(UnitOutcome.SUCCEEDED, plan.deleteUnit().apply(i));
        }
        verify(memberDao).deleteById(1L);
        verify(memberDao, never()).deleteById(2L);
        verify(memberDao, never()).deleteById(6L);
        verify(userDao).delete(imported);
        verify(userDao, never()).delete(other);
        verify(userDao, never()).delete(manual);
        verify(userDao, never()).delete(existing);
        verify(userDao, never()).delete(editedUser);
    }

    @Test
    void writeUnitSkipsWorkerWhoseResolvedUserIsAlreadyOnTheTeam() {
        UserEntity matched = user(20, false, null);
        matched.setName("Jan Kowalski");
        matched.setActive(true);
        when(userDao.findByRoleCode(TeamSectionWriter.WORKER_ROLE_CODE)).thenReturn(List.of(matched));
        Worker worker = mock(Worker.class);
        when(worker.name()).thenReturn("Jan Kowalski");
        when(worker.sheet()).thenReturn("Jan Kowalski");
        var plan = new TeamSectionWriter.Plan(
                List.of(new TeamSectionWriter.Item(worker, false, List.of())), List.of(),
                new NaturalKeyIndexes.Team(List.of(20L)), new AtomicInteger());

        assertEquals(UnitOutcome.SKIPPED, writer.writeUnit(ctx, plan, 0));
        assertEquals(1, plan.alreadyPresent().get());
        assertEquals(1, ctx.report().build().lists().get("alreadyPresent").size());
        verify(memberService, never()).assign(any(), any(), any());
    }
}
