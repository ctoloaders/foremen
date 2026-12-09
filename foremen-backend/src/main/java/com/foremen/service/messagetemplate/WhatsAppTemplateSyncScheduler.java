package com.foremen.service.messagetemplate;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

/**
 * FOR-05-07c (Requirement 18.6 b): refreshes the status of {@code PENDING} WhatsApp template versions on
 * a fixed delay (default 15 minutes). Active only when
 * {@code foremen.notifications.twilio.template-sync.enabled=true}. A single backend instance is assumed,
 * as for the other schedulers of the project ({@code @EnableScheduling} is already global).
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "foremen.notifications.twilio.template-sync.enabled", havingValue = "true")
public class WhatsAppTemplateSyncScheduler {

    private final WhatsAppTemplateSyncService syncService;

    public WhatsAppTemplateSyncScheduler(WhatsAppTemplateSyncService syncService) {
        this.syncService = syncService;
    }

    @Scheduled(initialDelayString = "PT1M",
            fixedDelayString = "${foremen.notifications.twilio.template-sync.interval:PT15M}")
    public void refreshPending() {
        try {
            WhatsAppTemplateSyncService.SyncResult result = syncService.refreshPending();
            if (result.available() && (result.refreshed() > 0 || result.failed() > 0)) {
                log.info("WhatsApp template status refresh refreshed={} failed={}", result.refreshed(), result.failed());
            }
        } catch (RuntimeException ex) {
            log.warn("WhatsApp template status refresh failed cause={}", ex.toString());
        }
    }
}
