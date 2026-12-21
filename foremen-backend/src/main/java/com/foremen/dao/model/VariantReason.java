package com.foremen.dao.model;

/** FOR-11-00 (R21.1): why a material option of a purchase position was retired into the history. */
public enum VariantReason {
    ANALOG,
    REPRICED,
    REJECTED,
    MANUAL,
    /** FOR-05-15 (R6.4): the client replaced the material (offer page / AI search). */
    CLIENT_CHOICE
}
