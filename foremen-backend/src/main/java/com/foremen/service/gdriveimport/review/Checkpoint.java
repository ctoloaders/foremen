package com.foremen.service.gdriveimport.review;

import java.util.LinkedHashMap;
import java.util.Map;

import com.foremen.service.gdriveimport.GdriveImportSectionCode;

/**
 * FOR-05-04b (Requirement 22.2; design B13) - one evaluated checkpoint of the review: a named check of a
 * section result with its {@code passed} of {@code total} figure.
 */
public record Checkpoint(String code, GdriveImportSectionCode section, Result result, int passed, int total,
                         Map<String, Object> params) {

    /** The result of a checkpoint; the names match {@code GDRIVE_IMPORT_CHECKPOINT_RESULTS} of the frontend. */
    public enum Result {
        PASSED, WARNED, FAILED, SKIPPED,
        /** FOR-05-04c (Requirement 28.6): not meaningful for the project status; outside score and verdict. */
        NOT_APPLICABLE
    }

    public Checkpoint {
        params = params == null ? Map.of() : Map.copyOf(params);
    }

    /** JSON shape of {@code GdriveImportCheckpointDto}. */
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("section", section.name());
        m.put("result", result.name());
        m.put("passed", passed);
        m.put("total", total);
        if (!params.isEmpty()) {
            m.put("params", new LinkedHashMap<>(params));
        }
        return m;
    }
}
