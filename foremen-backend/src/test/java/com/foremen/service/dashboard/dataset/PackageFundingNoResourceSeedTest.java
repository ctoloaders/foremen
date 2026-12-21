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
 * FOR-11-08 task 1.3 (R3.4) - {@code package_material_fundings} is the money link of a position, read only through
 * the position APIs. Changeset 428 seeds no {@code resources} row, so there is nothing for
 * {@code DatasetCoverageTest} to cover or exclude, and no seeded resource code names it.
 */
class PackageFundingNoResourceSeedTest {

    private static Path changesetsDir() {
        return Stream.of(Path.of("database_files/changesets"), Path.of("foremen-backend/database_files/changesets"))
                .filter(Files::isDirectory).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("changeset 428 inserts nothing into resources / role_resources")
    void changesetSeedsNoResource() throws IOException {
        String xml = Files.readString(changesetsDir().resolve("428-create-package-material-fundings.xml"));
        assertThat(xml).doesNotContain("tableName=\"resources\"")
                .doesNotContain("role_resources")
                .doesNotContain("role_resource_operations")
                .doesNotContain("INSERT INTO resources");
    }

    @Test
    @DisplayName("no seeded resource code and no dataset exclusion refers to the funding table")
    void noFundingCodeInSeedOrExclusions() throws IOException {
        Set<String> seeded = DatasetCoverageTest.seededResourceCodes();
        assertThat(seeded).noneMatch(c -> c.contains("PACKAGE_FUNDING") || c.contains("FUNDINGS"));
        assertThat(DatasetCoverage.excludedCodes()).noneMatch(c -> c.contains("PACKAGE_FUNDING"));
    }

    @Test
    @DisplayName("changeset 429 seeds the packageFunded template idempotently")
    void templateSeedIsIdempotent() throws IOException {
        String xml = Files.readString(changesetsDir().resolve("429-seed-package-funded-message-template.xml"));
        assertThat(xml).contains("notification.position.packageFunded")
                .contains("onFail=\"MARK_RAN\"")
                .contains("WHERE NOT EXISTS");
    }
}
