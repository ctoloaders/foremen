package com.foremen.service.gdriveimport.report;

import org.springframework.stereotype.Component;

import com.foremen.dao.model.GdriveImportStatus;
import com.foremen.service.gdriveimport.GdriveImportNotificationHook;
import com.foremen.service.offer.NotificationService;

import lombok.extern.slf4j.Slf4j;

/**
 * FOR-05-04b (Requirement 16; design B12) - best-effort in-app notification for a finished import job,
 * created through {@link NotificationService} for the user who started it. A cancelled job sends nothing.
 * Any failure is logged and swallowed. The terminator calls it only after winning the terminal update.
 */
@Slf4j
@Component
public class GdriveImportNotificationEmitter implements GdriveImportNotificationHook {

    static final String TYPE_COMPLETED = "notification.gdriveImport.completed";
    static final String TYPE_FAILED = "notification.gdriveImport.failed";

    private final NotificationService notificationService;

    public GdriveImportNotificationEmitter(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @Override
    public void onFinished(Long jobId, Long projectId, Long creatorId, GdriveImportStatus status,
                           String failureCode) {
        if (status == null) {
            return;
        }
        switch (status) {
            case COMPLETED, COMPLETED_WITH_WARNINGS -> emit(jobId, projectId, creatorId, TYPE_COMPLETED, null);
            case FAILED -> emit(jobId, projectId, creatorId, TYPE_FAILED, failureCode);
            default -> log.debug("Gdrive import {}: no notification for status {}", jobId, status);
        }
    }

    static String deepLink(Long projectId) {
        return "/projects/" + projectId;
    }

    private void emit(Long jobId, Long projectId, Long recipientId, String type, String body) {
        if (recipientId == null || projectId == null) {
            log.debug("Gdrive import {}: notification {} skipped, no recipient or project", jobId, type);
            return;
        }
        try {
            notificationService.create(recipientId, type, body, deepLink(projectId));
        } catch (Exception e) {
            log.warn("Gdrive import {}: notification {} for user {} failed: {}", jobId, type, recipientId,
                    e.toString());
        }
    }
}
