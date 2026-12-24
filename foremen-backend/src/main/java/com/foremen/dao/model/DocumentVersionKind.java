package com.foremen.dao.model;

/** FOR-05-08 Round 11 item 5: kind of a stored document version. */
public enum DocumentVersionKind {
    /** The original frozen or uploaded file; never rewritten. */
    ORIGINAL,
    /** The file produced after one signature was completed. */
    SIGNED_VERSION
}
