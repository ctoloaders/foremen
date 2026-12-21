package com.foremen.service.procurement.packagefunding;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.foremen.dao.ProjectMemberDao;
import com.foremen.dao.UserDao;
import com.foremen.dao.model.AssignmentStatus;
import com.foremen.dao.model.ProjectMemberEntity;
import com.foremen.dao.model.RoleEntity;
import com.foremen.dao.model.UserEntity;
import com.foremen.service.offer.NotificationService;

/**
 * FOR-11-08 task 3.5 (R7.1, R7.2): buyers and active project managers get the {@code packageFunded}
 * notification with {@code {material, project}} and the board deep link, each once.
 */
@ExtendWith(MockitoExtension.class)
class PackageFundingNotificationEmitterTest {

    @Mock NotificationService notificationService;
    @Mock UserDao userDao;
    @Mock ProjectMemberDao projectMemberDao;

    private static UserEntity user(long id, boolean active) {
        UserEntity u = new UserEntity();
        u.setId(id);
        u.setActive(active);
        return u;
    }

    private static ProjectMemberEntity member(long userId, String role, AssignmentStatus status) {
        ProjectMemberEntity m = new ProjectMemberEntity();
        m.setUser(user(userId, true));
        RoleEntity r = new RoleEntity();
        r.setCode(role);
        m.setProjectRole(r);
        m.setAssignmentStatus(status);
        return m;
    }

    @Test
    @DisplayName("notifies active buyers and active managers once, with params and deep link")
    void notifiesBuyersAndManagers() {
        when(userDao.findByRoleCode("BUYER")).thenReturn(List.of(user(1L, true), user(2L, false), user(3L, true)));
        when(projectMemberDao.findByProjectIdWithUserAndRole(5L)).thenReturn(List.of(
                member(3L, "MANAGER", AssignmentStatus.ACTIVE),
                member(4L, "MANAGER", AssignmentStatus.ACTIVE),
                member(6L, "MANAGER", AssignmentStatus.INACTIVE),
                member(7L, "FOREMAN", AssignmentStatus.ACTIVE)));
        PackageFundingNotificationEmitter emitter =
                new PackageFundingNotificationEmitter(notificationService, userDao, projectMemberDao);

        emitter.onFunded(new PackageFundedEvent(11L, 5L, "Tile (Acme)", "Flat 12"));

        Map<String, Object> params = Map.of("material", "Tile (Acme)", "project", "Flat 12");
        String link = "/deliveries/board?project=5&position=11";
        verify(notificationService).create(eq(1L), eq("notification.position.packageFunded"), eq(params), eq(null), eq(link));
        verify(notificationService).create(eq(3L), eq("notification.position.packageFunded"), eq(params), eq(null), eq(link));
        verify(notificationService).create(eq(4L), eq("notification.position.packageFunded"), eq(params), eq(null), eq(link));
        verify(notificationService, never()).create(eq(2L), any(), any(), any(), any());
        verify(notificationService, never()).create(eq(6L), any(), any(), any(), any());
        verify(notificationService, never()).create(eq(7L), any(), any(), any(), any());
    }

    @Test
    @DisplayName("a failing recipient does not stop the others")
    void failureIsSwallowed() {
        when(userDao.findByRoleCode("BUYER")).thenReturn(List.of(user(1L, true), user(2L, true)));
        when(projectMemberDao.findByProjectIdWithUserAndRole(5L)).thenReturn(List.of());
        when(notificationService.create(eq(1L), any(), any(), any(), any())).thenThrow(new RuntimeException("boom"));
        PackageFundingNotificationEmitter emitter =
                new PackageFundingNotificationEmitter(notificationService, userDao, projectMemberDao);

        emitter.onFunded(new PackageFundedEvent(11L, 5L, "Tile", "Flat"));

        verify(notificationService).create(eq(2L), eq("notification.position.packageFunded"), any(), any(), any());
    }
}
