package com.foremen.controller;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.foremen.config.security.PermissionResource;
import com.foremen.config.security.RequiresPermission;
import com.foremen.service.messagetemplate.MessageTemplateAdminService;
import com.foremen.service.messagetemplate.MessageTemplateAdminService.MessageTemplateView;
import com.foremen.service.messagetemplate.MessageTemplateAdminService.UpdateRequest;

import lombok.RequiredArgsConstructor;

/**
 * FOR-05-07c (Requirements 17.1-17.3, 15.3): admin API of message templates.
 *
 * <p>Guarded by {@code MESSAGE_TEMPLATES}: list is {@code READ}, update is {@code UPDATE}. Every handler
 * carries a method-level {@link RequiresPermission} (bespoke, non-{@code AdminController} controller), so
 * {@code PermissionAnnotationValidator} classifies it complete. Not project-scoped.
 */
@RestController
@RequestMapping("/api/message-templates")
@RequiredArgsConstructor
@PermissionResource(MessageTemplateController.RESOURCE)
public class MessageTemplateController {

    static final String RESOURCE = "MESSAGE_TEMPLATES";

    private final MessageTemplateAdminService service;

    /** Paged list with the WhatsApp status per locale; {@code query} searches key and both texts. */
    @GetMapping
    @RequiresPermission(resource = RESOURCE, operation = "READ")
    public ResponseEntity<Page<MessageTemplateView>> list(
            Pageable pageable,
            @RequestParam(name = "query", required = false) String query) {
        return ResponseEntity.ok(service.list(pageable, query));
    }

    /** Updates {@code textRu}, {@code textPl}, {@code whatsappSync}; 422 on validation errors. */
    @PutMapping("/{id}")
    @RequiresPermission(resource = RESOURCE, operation = "UPDATE")
    public ResponseEntity<MessageTemplateView> update(@PathVariable Long id, @RequestBody UpdateRequest request) {
        return ResponseEntity.ok(service.update(id, request));
    }
}
