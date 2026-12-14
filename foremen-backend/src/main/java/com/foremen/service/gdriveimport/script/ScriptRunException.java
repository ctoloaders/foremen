package com.foremen.service.gdriveimport.script;

/** FOR-05-04b - a parser run that produced no usable envelope. {@link #code()} is a stable report code. */
public class ScriptRunException extends RuntimeException {

    public enum Code {
        /** The interpreter could not be started or the scripts are not available. */
        START_FAILED,
        /** The script did not end within {@code script-timeout}; the process was killed. */
        TIMEOUT,
        /** Non-zero exit code. */
        CRASH,
        /** stdout is empty, not JSON, or not a JSON object. */
        INVALID_JSON,
        /** stdout is larger than the cap; the process was killed. */
        OUTPUT_TOO_LARGE,
        /** The JSON is valid but violates the parser contract (design B3). */
        SCHEMA_VIOLATION
    }

    private final Code code;

    public ScriptRunException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public ScriptRunException(Code code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public Code code() {
        return code;
    }
}
