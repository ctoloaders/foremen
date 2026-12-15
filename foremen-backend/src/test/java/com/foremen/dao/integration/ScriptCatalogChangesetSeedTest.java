package com.foremen.dao.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * FOR-05-04c task 1.1 — the spec adds no resource: changeset {@code 415} seeds nothing into
 * {@code resources} / {@code role_resources} (so {@code DatasetCoverageTest} needs no new dataset or
 * exclusion), is guarded with {@code onFail="MARK_RAN"}, and is registered in the changelog.
 *
 * <p>Validates: Requirements 1.1, 1.2
 */
class ScriptCatalogChangesetSeedTest {

    private static Path backendFile(String relative) {
        return Stream.of(Path.of(relative), Path.of("foremen-backend").resolve(relative))
                .filter(Files::exists).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("changeset 415 seeds no resource and every changeset is guarded with MARK_RAN")
    void noResourceSeed() throws IOException {
        String xml = Files.readString(backendFile("database_files/changesets/415-gdrive-import-script-versions.xml"));
        assertThat(xml).doesNotContain("tableName=\"resources\"")
                .doesNotContain("tableName=\"role_resources\"")
                .doesNotContain("tableName=\"role_resource_operations\"");
        long changeSets = xml.split("<changeSet ", -1).length - 1L;
        long guards = xml.split("<preConditions onFail=\"MARK_RAN\">", -1).length - 1L;
        assertThat(changeSets).isPositive();
        assertThat(guards).isEqualTo(changeSets);
    }

    @Test
    @DisplayName("changeset 415 is included in changelog.xml")
    void registeredInChangelog() throws IOException {
        String changelog = Files.readString(backendFile("database_files/changelog.xml"));
        assertThat(changelog).contains("database_files/changesets/415-gdrive-import-script-versions.xml");
    }
}
