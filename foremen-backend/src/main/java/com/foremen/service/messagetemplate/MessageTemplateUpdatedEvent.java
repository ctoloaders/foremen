package com.foremen.service.messagetemplate;

/**
 * FOR-05-07c (Requirement 18.6c): published by {@link MessageTemplateAdminService#update} inside the
 * update transaction. The WhatsApp sync listens for it (after commit) and syncs that one template.
 */
public record MessageTemplateUpdatedEvent(Long templateId, String key, boolean textChanged) { }
