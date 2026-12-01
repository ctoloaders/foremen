package com.foremen.service.client;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.foremen.dao.ProjectMemberDao;
import com.foremen.dao.model.ProjectMemberEntity;
import com.foremen.dao.model.RoleEntity;
import com.foremen.dao.model.UserEntity;
import com.foremen.service.offer.NotificationService;

/** FOR-05-14 R2.7: the two client-data notification types, recipients and deep links. */
@ExtendWith(MockitoExtension.class)
class ClientDataNotificationEmitterTest {

    @Mock
    private NotificationService notificationService;
    @Mock
    private ProjectMemberDao projectMemberDao;
    @InjectMocks
    private ClientDataNotificationEmitter emitter;

    private static ProjectMemberEntity member(long userId, String role) {
        UserEntity user = new UserEntity();
        user.setId(userId);
        RoleEntity r = new RoleEntity();
        r.setCode(role);
        ProjectMemberEntity m = new ProjectMemberEntity();
        m.setUser(user);
        m.setProjectRole(r);
        return m;
    }

    @Test
    void clientSaveNotifiesManagersOfEveryClientProject() {
        when(projectMemberDao.findDistinctProjectIdsByUserId(5L)).thenReturn(Set.of(40L));
        when(projectMemberDao.findByProjectIdWithUserAndRole(40L)).thenReturn(List.of(
                member(5L, "CLIENT"), member(9L, "MANAGER"), member(10L, "FOREMAN")));

        emitter.onClientDataSaved(new ClientDataSavedEvent(5L, true));

        verify(notificationService).create(eq(9L), eq("notification.clientData.filled"), isNull(), eq("/projects/40"));
        verify(notificationService, never()).create(eq(10L), any(), any(), any());
        verify(notificationService, never()).create(eq(5L), any(), any(), any());
    }

    @Test
    void staffSaveNotifiesTheClientWithCabinetLink() {
        emitter.onClientDataSaved(new ClientDataSavedEvent(5L, false));

        verify(notificationService).create(eq(5L), eq("notification.clientData.filledByStaff"), isNull(),
                eq(ClientDataNotificationEmitter.CABINET_LINK));
    }
}
