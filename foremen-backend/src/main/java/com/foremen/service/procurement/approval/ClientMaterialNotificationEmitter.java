package com.foremen.service.procurement.approval;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.foremen.dao.ProjectMemberDao;
import com.foremen.dao.model.AssignmentStatus;
import com.foremen.dao.model.ProjectMemberEntity;
import com.foremen.service.offer.NotificationService;

import lombok.extern.slf4j.Slf4j;

/**
 * FOR-05-15 (Requirement 7): tells the active project managers when the client added or replaced a material
 * from the AI search. AFTER_COMMIT, best-effort, one notification per manager through
 * {@link NotificationService#create}.
 */
@Slf4j
@Component
public class ClientMaterialNotificationEmitter {

    static final String TYPE_ADDED = "notification.position.clientAdded";
    static final String TYPE_REPLACED = "notification.position.clientReplaced";
    static final String MANAGER_ROLE = "MANAGER";

    private final NotificationService notificationService;
    private final ProjectMemberDao projectMemberDao;

    public ClientMaterialNotificationEmitter(NotificationService notificationService,
                                             ProjectMemberDao projectMemberDao) {
        this.notificationService = notificationService;
        this.projectMemberDao = projectMemberDao;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onAdded(ClientMaterialAddedEvent event) {
        if (event == null || event.projectId() == null) {
            return;
        }
        emit(event.projectId(), TYPE_ADDED, Map.of("material", nz(event.material())),
                "/projects/" + event.projectId() + "/positionApprovals?position=" + event.positionId());
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onReplaced(ClientMaterialReplacedEvent event) {
        if (event == null || event.projectId() == null) {
            return;
        }
        String link = "LINE".equals(event.targetKind())
                ? "/projects/" + event.projectId() + "/estimate?line=" + event.targetId()
                : "/projects/" + event.projectId() + "/positionApprovals?position=" + event.targetId();
        emit(event.projectId(), TYPE_REPLACED,
                Map.of("oldMaterial", nz(event.oldMaterial()), "newMaterial", nz(event.newMaterial())), link);
    }

    private void emit(Long projectId, String type, Map<String, Object> params, String link) {
        Set<Long> recipients = new LinkedHashSet<>();
        try {
            List<ProjectMemberEntity> members = projectMemberDao.findByProjectIdWithUserAndRole(projectId);
            if (members != null) {
                for (ProjectMemberEntity m : members) {
                    if (m != null && m.getAssignmentStatus() == AssignmentStatus.ACTIVE
                            && m.getProjectRole() != null && m.getUser() != null && m.getUser().getId() != null
                            && Objects.equals(MANAGER_ROLE, m.getProjectRole().getCode())) {
                        recipients.add(m.getUser().getId());
                    }
                }
            }
        } catch (Exception e) {
            log.error("Failed to resolve recipients for {} (project {})", type, projectId, e);
            return;
        }
        for (Long userId : recipients) {
            try {
                notificationService.create(userId, type, params, null, link);
            } catch (Exception e) {
                log.error("Failed to emit notification {} to user {} (project {})", type, userId, projectId, e);
            }
        }
    }

    private static String nz(String value) {
        return value == null ? "" : value;
    }
}
