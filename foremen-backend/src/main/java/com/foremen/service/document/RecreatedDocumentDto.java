package com.foremen.service.document;

import java.util.List;

import com.foremen.dao.model.SignatureLevel;
import com.foremen.dao.model.SignatureMethod;

/**
 * FOR-05-08 Round 11 item 4: result of voiding a pending document and creating its next version.
 *
 * @param document the new DRAFT document
 * @param voidedDocumentId the id of the document that was voided
 * @param signers  the signer set of the voided document, to pre-fill the request-signatures dialog
 */
public record RecreatedDocumentDto(SignableDocumentDto document, Long voidedDocumentId,
                                   List<PlannedSigner> signers) {

    /** One signer of the voided document. */
    public record PlannedSigner(Long signerUserId, String signerRole, SignatureMethod method,
                                SignatureLevel level) {
    }
}
