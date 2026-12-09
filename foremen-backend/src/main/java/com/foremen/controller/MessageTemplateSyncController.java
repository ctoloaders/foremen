package com.foremen.controller;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.foremen.config.security.RequiresPermission;
import com.foremen.service.messagetemplate.WhatsAppTemplateSyncService;
import com.foremen.service.messagetemplate.WhatsAppTemplateSyncService.SyncResult;

import lombok.RequiredArgsConstructor;

/**
 * FOR-05-07c (Requirement 18.6 a): admin actions that synchronise message templates with WhatsApp. Both
 * handlers are guarded by {@code MESSAGE_TEMPLATES} / {@code UPDATE} through a method-level
 * {@link RequiresPermission}. The response is {@code 200} with {@code available=false} when Twilio is not
 * configured (R18.7).
 */
@RestController
@RequestMapping("/api/message-templates")
@RequiredArgsConstructor
public class MessageTemplateSyncController {

    private static final String RESOURCE = "MESSAGE_TEMPLATES";
    private static final String UPDATE = "UPDATE";

    private final WhatsAppTemplateSyncService syncService;

    @PostMapping("/sync")
    @RequiresPermission(resource = RESOURCE, operation = UPDATE)
    public SyncResult syncAll() {
        return syncService.syncAll();
    }

    @PostMapping("/{id}/sync")
    @RequiresPermission(resource = RESOURCE, operation = UPDATE)
    public SyncResult syncOne(@PathVariable Long id) {
        return syncService.syncOne(id);
    }
}
