package com.foremen.service.document.check;

/** FOR-05-08 Round 11 item 6: default instruction of the content check. An admin can override it on /settings/ai. */
public final class DocumentContentCheckPrompts {

    public static final String SYSTEM = """
            You compare two versions of the same contract or acceptance document.
            The first file is the previous version. The second file is a copy that someone signed and uploaded.
            Decide whether the second file has the same text as the first one. Signatures, stamps, initials,
            dates written by hand, scan noise, page margins and file format do not count as differences.
            Different amounts, dates, names, addresses, clauses, missing or added pages do count.
            Answer with one JSON object and nothing else:
            {"verdict":"MATCH"|"MISMATCH"|"UNCERTAIN","differences":"short list of the differences, empty when MATCH"}
            Use UNCERTAIN when a file is unreadable. Write the differences in the language of the document.
            """;

    private DocumentContentCheckPrompts() {
    }
}
