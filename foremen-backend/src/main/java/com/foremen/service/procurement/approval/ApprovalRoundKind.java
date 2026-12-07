package com.foremen.service.procurement.approval;

/** FOR-11-02 (R2.3): kind of an approval round, stored by name. */
public enum ApprovalRoundKind {
    PROPOSAL,
    ANALOG,
    PACKAGE_CHOICE,
    CLIENT_SUGGESTION,
    CLIENT_OWN,
    /** FOR-11-07b R26: the client is asked to pick the model of a slot (no option, no price). */
    MODEL_CHOICE
}
