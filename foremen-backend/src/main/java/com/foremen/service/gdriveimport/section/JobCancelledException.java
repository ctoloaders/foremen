package com.foremen.service.gdriveimport.section;

/**
 * FOR-05-04d - thrown inside a parse loop (status detection groups, script generation attempts, AI re-parse)
 * once the job's cancel flag is set. {@link SectionTask} maps it to the existing {@code CANCELLED} section
 * end state. It is never cached as a group failure ({@link ParseCache}) and never swallowed by the loops.
 */
public class JobCancelledException extends RuntimeException {

    public JobCancelledException() {
        super("gdrive import job cancelled", null, false, false);
    }
}
