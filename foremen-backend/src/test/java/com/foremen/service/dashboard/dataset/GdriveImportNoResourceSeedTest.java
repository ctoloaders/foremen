package com.foremen.service.dashboard.dataset;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * FOR-05-04b task 1.1 (design D9) — the Google Drive import adds no managed entity: changeset 412
 * seeds no {@code resources} row, no seeded resource code mentions the import, and the dataset
 * exclusion list is untouched (so {@code DatasetCoverageTest} needs no change).
 *
 * <p>Validates: Requirements 18.1
 */
class GdriveImportNoResourceSeedTest {

    private static Path changesetsDir() {
        return Stream.of(Path.of("database_files/changesets"), Path.of("foremen-backend/database_files/changesets"))
                .filter(Files::isDirectory).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("changeset 412 inserts nothing into resources / role_resources")
    void changesetSeedsNoResource() throws IOException {
        String xml = Files.readString(changesetsDir().resolve("412-create-gdrive-import.xml"));
        assertThat(xml).doesNotContain("tableName=\"resources\"")
                .doesNotContain("role_resources")
                .doesNotContain("role_resource_operations")
                .doesNotContain("INSERT INTO resources");
    }

    @Test
    @DisplayName("no seeded resource code and no dataset exclusion refers to the Drive import")
    void noImportCodeInSeedOrExclusions() throws IOException {
        Set<String> seeded = DatasetCoverageTest.seededResourceCodes();
        assertThat(seeded).noneMatch(c -> c.contains("GDRIVE") || c.contains("IMPORT"));
        assertThat(DatasetCoverage.excludedCodes()).noneMatch(c -> c.contains("GDRIVE"));
    }
}
