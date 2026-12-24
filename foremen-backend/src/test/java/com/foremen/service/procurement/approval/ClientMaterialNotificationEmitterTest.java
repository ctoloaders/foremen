package com.foremen.service.procurement.approval;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.foremen.dao.ProjectMemberDao;
import com.foremen.dao.model.AssignmentStatus;
import com.foremen.dao.model.ProjectMemberEntity;
import com.foremen.dao.model.RoleEntity;
import com.foremen.dao.model.UserEntity;
import com.foremen.service.offer.NotificationService;

/** FOR-05-15 Requirement 7: the active managers are told when the client adds or replaces a material. */
class ClientMaterialNotificationEmitterTest {

    private final NotificationService notifications = mock(NotificationService.class);
    private final ProjectMemberDao members = mock(ProjectMemberDao.class);
    private final ClientMaterialNotificationEmitter emitter =
            new ClientMaterialNotificationEmitter(notifications, members);

    @Test
    @DisplayName("added: every active manager gets notification.position.clientAdded with the planner deep link")
    void addedNotifiesActiveManagersOnly() {
        when(members.findByProjectIdWithUserAndRole(5L)).thenReturn(List.of(
                member(11L, "MANAGER", AssignmentStatus.ACTIVE),
                member(12L, "MANAGER", AssignmentStatus.INACTIVE),
                member(13L, "CLIENT", AssignmentStatus.ACTIVE)));

        emitter.onAdded(new ClientMaterialAddedEvent(5L, 77L, "Tile X"));

        verify(notifications).create(eq(11L), eq("notification.position.clientAdded"),
                eq(Map.<String, Object>of("material", "Tile X")), isNull(),
                eq("/projects/5/positionApprovals?position=77"));
        verify(notifications, never()).create(eq(12L), any(), any(), any(), any());
        verify(notifications, never()).create(eq(13L), any(), any(), any(), any());
    }

    @Test
    @DisplayName("replaced: params carry the old and the new material, the link points to the estimate line")
    void replacedCarriesBothMaterials() {
        when(members.findByProjectIdWithUserAndRole(5L)).thenReturn(List.of(
                member(11L, "MANAGER", AssignmentStatus.ACTIVE)));

        emitter.onReplaced(new ClientMaterialReplacedEvent(5L, 8L, "LINE", "Old", "New"));

        verify(notifications).create(eq(11L), eq("notification.position.clientReplaced"),
                eq(Map.<String, Object>of("oldMaterial", "Old", "newMaterial", "New")), isNull(),
                eq("/projects/5/estimate?line=8"));
    }

    private static ProjectMemberEntity member(long userId, String roleCode, AssignmentStatus status) {
        UserEntity user = new UserEntity();
        user.setId(userId);
        RoleEntity role = new RoleEntity();
        role.setCode(roleCode);
        ProjectMemberEntity m = new ProjectMemberEntity();
        m.setUser(user);
        m.setProjectRole(role);
        m.setAssignmentStatus(status);
        return m;
    }
}
