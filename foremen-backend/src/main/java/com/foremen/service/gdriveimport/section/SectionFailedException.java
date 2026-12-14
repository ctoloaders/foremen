package com.foremen.service.gdriveimport.section;

/** FOR-05-04b - a writer ends its whole section as {@code FAILED} with a coded reason. */
public class SectionFailedException extends RuntimeException {

    private final String failureCode;

    public SectionFailedException(String failureCode) {
        super(failureCode);
        this.failureCode = failureCode;
    }

    public SectionFailedException(String failureCode, Throwable cause) {
        super(failureCode, cause);
        this.failureCode = failureCode;
    }

    public String failureCode() {
        return failureCode;
    }
}
