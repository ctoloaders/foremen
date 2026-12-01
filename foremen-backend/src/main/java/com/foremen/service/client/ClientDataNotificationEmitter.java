package com.foremen.service.client;

import java.util.LinkedHashSet;
import java.util.Set;

import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.foremen.dao.ProjectMemberDao;
import com.foremen.dao.model.ProjectMemberEntity;
import com.foremen.service.offer.NotificationService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * FOR-05-14 (R2.7): turns a {@link ClientDataSavedEvent} into in-app notifications through the generic
 * {@link NotificationService}, after the saving transaction commits. Best effort: a failure is logged
 * and never reaches the caller.
 *
 * <ul>
 *   <li>{@value #TYPE_FILLED}: the client saved their own data; recipients are the MANAGER members of
 *       every project of the client, deep link to that project's workspace;</li>
 *   <li>{@value #TYPE_FILLED_BY_STAFF}: staff saved the data; recipient is the client, deep link to
 *       the client cabinet data page.</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ClientDataNotificationEmitter {

    /** Notification type (i18n key): the client filled their data. */
    public static final String TYPE_FILLED = "notification.clientData.filled";

    /** Notification type (i18n key): staff filled the client's data. */
    public static final String TYPE_FILLED_BY_STAFF = "notification.clientData.filledByStaff";

    /** Deep link to the client cabinet data page. */
    public static final String CABINET_LINK = "/client-profile";

    private static final String MANAGER_ROLE = "MANAGER";

    private final NotificationService notificationService;
    private final ProjectMemberDao projectMemberDao;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onClientDataSaved(ClientDataSavedEvent event) {
        if (event == null || event.clientUserId() == null) {
            return;
        }
        try {
            if (event.savedByClient()) {
                notifyManagers(event.clientUserId());
            } else {
                send(event.clientUserId(), TYPE_FILLED_BY_STAFF, CABINET_LINK);
            }
        } catch (Exception e) {
            log.error("Failed to emit client data notification for client user {}", event.clientUserId(), e);
        }
    }

    private void notifyManagers(Long clientUserId) {
        Set<Long> projectIds = projectMemberDao.findDistinctProjectIdsByUserId(clientUserId);
        for (Long projectId : new LinkedHashSet<>(projectIds)) {
            Set<Long> managers = new LinkedHashSet<>();
            for (ProjectMemberEntity member : projectMemberDao.findByProjectIdWithUserAndRole(projectId)) {
                if (member.getProjectRole() != null && MANAGER_ROLE.equals(member.getProjectRole().getCode())
                        && member.getUser() != null) {
                    managers.add(member.getUser().getId());
                }
            }
            for (Long managerId : managers) {
                send(managerId, TYPE_FILLED, "/projects/" + projectId);
            }
        }
    }

    private void send(Long recipientId, String type, String deepLink) {
        try {
            notificationService.create(recipientId, type, null, deepLink);
        } catch (Exception e) {
            log.error("Failed to emit {} to user {}", type, recipientId, e);
        }
    }
}
