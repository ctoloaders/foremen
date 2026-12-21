package com.foremen.service.procurement.packagefunding;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.foremen.dao.ProjectMemberDao;
import com.foremen.dao.UserDao;
import com.foremen.dao.model.AssignmentStatus;
import com.foremen.dao.model.ProjectMemberEntity;
import com.foremen.dao.model.RoleEntity;
import com.foremen.dao.model.UserEntity;
import com.foremen.service.offer.NotificationService;

import lombok.extern.slf4j.Slf4j;

/**
 * FOR-11-08 (R7.1, R7.2): best-effort in-app notification {@value #TYPE} to every active {@code BUYER} user and
 * the active project managers when a package position is funded. Emitted after commit through
 * {@link NotificationService#create}; a failure is logged and never rolls back the funding.
 */
@Slf4j
@Component
public class PackageFundingNotificationEmitter {

    static final String TYPE = "notification.position.packageFunded";
    static final String BUYER_ROLE = "BUYER";
    static final String MANAGER_ROLE = "MANAGER";
    /** The delivery board (FOR-11-07b); the funded position is in its WITH_BUYER column. */
    static final String DEEP_LINK = "/deliveries/board?project=%d&position=%d";

    private final NotificationService notificationService;
    private final UserDao userDao;
    private final ProjectMemberDao projectMemberDao;

    public PackageFundingNotificationEmitter(NotificationService notificationService, UserDao userDao,
                                             ProjectMemberDao projectMemberDao) {
        this.notificationService = notificationService;
        this.userDao = userDao;
        this.projectMemberDao = projectMemberDao;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onFunded(PackageFundedEvent event) {
        if (event == null || event.positionId() == null) {
            return;
        }
        Set<Long> recipients = new LinkedHashSet<>();
        try {
            List<UserEntity> buyers = userDao.findByRoleCode(BUYER_ROLE);
            if (buyers != null) {
                for (UserEntity user : buyers) {
                    if (user != null && user.isActive() && user.getId() != null) {
                        recipients.add(user.getId());
                    }
                }
            }
            if (event.projectId() != null) {
                List<ProjectMemberEntity> members = projectMemberDao.findByProjectIdWithUserAndRole(event.projectId());
                if (members != null) {
                    for (ProjectMemberEntity member : members) {
                        Long id = activeManagerUserId(member);
                        if (id != null) {
                            recipients.add(id);
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.error("Failed to resolve recipients for funded package position {}", event.positionId(), e);
            return;
        }
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("material", event.material() == null ? "" : event.material());
        params.put("project", event.project() == null ? "" : event.project());
        String link = String.format(DEEP_LINK, event.projectId(), event.positionId());
        for (Long userId : recipients) {
            try {
                notificationService.create(userId, TYPE, params, null, link);
            } catch (Exception e) {
                log.error("Failed to emit notification {} to user {}", TYPE, userId, e);
            }
        }
    }

    private static Long activeManagerUserId(ProjectMemberEntity member) {
        if (member == null || member.getAssignmentStatus() != AssignmentStatus.ACTIVE) {
            return null;
        }
        RoleEntity role = member.getProjectRole();
        if (role == null || !MANAGER_ROLE.equals(role.getCode())) {
            return null;
        }
        UserEntity user = member.getUser();
        return user == null ? null : user.getId();
    }
}
