package com.foremen.dao.model;

/** FOR-05-08 Round 11 item 6: how a content check reached its verdict. */
public enum ContentCheckMethod {
    /** Equal checksum, no further work. */
    CHECKSUM,
    /** Embedded PDF text compared without a model. */
    TEXT,
    /** A model compared the files. */
    AI,
    /** No comparison was possible (model disabled or failed). */
    NONE
}
