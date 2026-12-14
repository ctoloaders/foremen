package com.foremen.service.gdriveimport.writer;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** FOR-05-04b task 4.2 - name and address resolution order (Requirement 5.1). */
class ProjectCardResolverTest {

    @Test
    void nameOrderIsEnteredThenInwestycjaThenFileName() {
        assertThat(ProjectCardResolver.resolveName(" My ", "Inw", "file")).isEqualTo("My");
        assertThat(ProjectCardResolver.resolveName(" ", "Inw", "file")).isEqualTo("Inw");
        assertThat(ProjectCardResolver.resolveName(null, null, "file")).isEqualTo("file");
    }

    @Test
    void addressIsTakenFromTheFileNameWhenItHasAPostalCode() {
        assertThat(ProjectCardResolver.addressFromFileName(
                "lok.254, Karola Taylora 15, 02-495 Warszawa DOP (Pakiet Comfort)"))
                .isEqualTo("Karola Taylora 15, 02-495 Warszawa");
        assertThat(ProjectCardResolver.addressFromFileName("_Noakowskiego 16, 00-664 Warszawa"))
                .isEqualTo("Noakowskiego 16, 00-664 Warszawa");
    }

    @Test
    void addressIsEmptyWithoutPostalCodeOrStreet() {
        assertThat(ProjectCardResolver.addressFromFileName("lok254")).isNull();
        assertThat(ProjectCardResolver.addressFromFileName("Remont, 00-664 Warszawa")).isNull();
        assertThat(ProjectCardResolver.addressFromFileName(null)).isNull();
    }

    @Test
    void fallbackNameIsTheFileStemOrImport() {
        assertThat(ProjectCardResolver.isFallbackName("lok254", "lok254")).isTrue();
        assertThat(ProjectCardResolver.isFallbackName("Import", "lok254")).isTrue();
        assertThat(ProjectCardResolver.isFallbackName("Typed by user", "lok254")).isFalse();
    }
}
