package com.foremen.dao.model;

/** FOR-05-15 (R1.5): how an estimate work line or material row came to be. */
public enum LineOrigin {
    /** Created by applying an offer package. */
    PACKAGE,
    /** Added by a user (always priced as over-package). */
    MANUAL
}
