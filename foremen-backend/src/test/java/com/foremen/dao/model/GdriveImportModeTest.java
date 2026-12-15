package com.foremen.dao.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;

import org.junit.jupiter.api.Test;

/** FOR-05-04c task 8.1 (Requirement 10.2; design A8). */
class GdriveImportModeTest {

    @Test
    void nullJobModeAndTargetsAreReadAsInitialImportAndAllSections() {
        GdriveImportJobEntity job = new GdriveImportJobEntity();
        assertThat(job.effectiveMode()).isEqualTo(GdriveImportMode.INITIAL_IMPORT);
        assertThat(job.targetSectionsOrAll()).isNull();
        job.setTargetSections(new String[] {"ROOMS"});
        job.setEffectiveMode(GdriveImportMode.IMPORT_AND_REPLACE);
        assertThat(job.effectiveMode()).isEqualTo(GdriveImportMode.IMPORT_AND_REPLACE);
        assertThat(job.targetSectionsOrAll()).containsExactly("ROOMS");
    }

    @Test
    void sectionOverrideWinsOverJobMode() {
        GdriveImportSectionEntity s = new GdriveImportSectionEntity();
        assertThat(s.effectiveMode(GdriveImportMode.IMPORT_ONLY)).isEqualTo(GdriveImportMode.IMPORT_ONLY);
        s.setModeOverride("DELETE_IMPORTED");
        assertThat(s.effectiveMode(GdriveImportMode.IMPORT_ONLY)).isEqualTo(GdriveImportMode.DELETE_IMPORTED);
    }

    @Test
    void deletingStageSitsBeforeParsing() {
        assertThat(Arrays.asList(GdriveImportSectionStage.values()))
                .containsSubsequence(GdriveImportSectionStage.WAITING, GdriveImportSectionStage.DELETING,
                        GdriveImportSectionStage.PARSING);
    }
}
