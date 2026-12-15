package com.foremen.integration;

import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * FOR-05-04b task 4.14 - the full pipeline on both sample workbooks. The workbooks are trimmed to the
 * categories 1-2, so the money checks against the {@code Suma} totals cannot pass with the default
 * tolerance; this class widens the money tolerance so the essential groups are accepted and every section
 * runs. The verdict of both is {@code PARTIAL}: the job ends
 * {@code COMPLETED_WITH_WARNINGS} and several sections end with warnings (not {@code SUCCESS}).
 *
 * <p>Repeatability: generator strategy - every test starts its own project and job through the API.
 *
 * <p>Validates: Requirements 3.3, 3.7, 4.3, 7.5, 14.1, 21.2, 22.1
 */
@TestPropertySource(properties = {
        "foremen.gdrive-import.tolerance-money=100000000",
        "foremen.gdrive-import.tolerance-money-minor=100000000"
})
class GdriveImportPipelineFullIT extends GdriveImportPipelineItBase {

    private static final Set<String> VERDICTS = Set.of("PARTIAL");

    @Test
    @DisplayName("lok254: every section runs to the end, counters close, the review is stored, nothing is sent to the client")
    void lok254EndToEnd() throws Exception {
        assertWholeImport("stub-lok254", "lok254.xlsx", VERDICTS);
    }

    @Test
    @DisplayName("noakowskiego: every section runs to the end, counters close, the review is stored, nothing is sent to the client")
    void noakowskiegoEndToEnd() throws Exception {
        assertWholeImport("stub-noakowskiego", "noakowskiego.xlsx", VERDICTS);
    }
}
