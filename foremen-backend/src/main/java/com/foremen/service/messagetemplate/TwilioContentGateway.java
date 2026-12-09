package com.foremen.service.messagetemplate;

import java.util.Map;

/**
 * FOR-05-07c (Requirement 18): thin boundary over the Twilio Content API, so the sync logic can be
 * tested against a stub. The production implementation is {@link TwilioContentSdkGateway}.
 */
public interface TwilioContentGateway {

    /** Creates a {@code twilio/text} Content template and returns its SID ({@code HX...}). */
    String createTextContent(String friendlyName, String language, String body, Map<String, String> sampleVariables);

    /** Submits the Content template for WhatsApp approval (category {@code UTILITY}). */
    void submitWhatsAppApproval(String contentSid, String approvalName);

    /** Fetches the current WhatsApp approval state of a Content template. */
    ApprovalState fetchWhatsAppApproval(String contentSid);

    /**
     * Raw approval state as reported by Twilio / Meta.
     *
     * @param status          lower-case Twilio status ({@code approved}, {@code rejected}, {@code pending}, ...)
     * @param rejectionReason reason text when rejected, otherwise {@code null}
     */
    record ApprovalState(String status, String rejectionReason) { }
}
