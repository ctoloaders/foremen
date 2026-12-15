package com.foremen.service.gdriveimport.script.catalog;

import java.nio.file.Path;
import java.util.List;

import com.foremen.service.gdriveimport.parse.ParseGroup;

/**
 * FOR-05-04c (design B1/B3, Requirements 3.1, 3.7) - writes a new parser script for a group when every
 * version of the catalog failed. A disabled generator reports {@link #isEnabled()} false and the caller
 * proceeds to the AI re-parse fallback.
 */
public interface ScriptGenerator {

    /** Whether generation is available; false means the caller skips generation (Requirement 3.7). */
    boolean isEnabled();

    /**
     * @param group           the group whose script is rewritten
     * @param failingSource   source of the version that was tried last
     * @param failureMessages structural/validator failure messages of that attempt
     * @param workbook        the downloaded workbook; a bounded dump of its group sheets is sent
     * @return the new source, or a failure; never throws
     */
    ScriptGenerationOutcome generate(ParseGroup group, String failingSource, List<String> failureMessages,
            Path workbook);
}
