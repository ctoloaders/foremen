package com.foremen.service.gdriveimport;

import java.util.Arrays;
import java.util.List;

/**
 * FOR-05-04b (design B2) — the section processes of an import job, the workbook tabs each one reads
 * and the sections it waits for. One {@code gdrive_import_sections} row exists per code and job.
 */
public enum GdriveImportSectionCode {
    PROJECT(List.of("Suma", "Harmonogram prac")),
    ROOMS(List.of("Wymiary"), "PROJECT"),
    ESTIMATE(List.of("Oferta"), "ROOMS"),
    OFFER(List.of("Oferta"), "ESTIMATE"),
    ANNEXES(List.of("Dodatkowe"), "OFFER"),
    TEAM(List.of("Lista pracowników"), "PROJECT"),
    SCHEDULE(List.of("Harmonogram prac"), "ESTIMATE", "TEAM"),
    WORK_REPORTS(List.of("Lista pracowników"), "SCHEDULE"),
    MATERIALS(List.of("Mat. budowlane", "Mat. wykończeniowe"), "PROJECT"),
    PAYMENTS(List.of("Rozliczenie"), "OFFER"),
    DELIVERIES(List.of("Harmonogram dostaw"), "PROJECT");

    private final List<String> tabs;
    private final List<String> dependsOnNames;

    GdriveImportSectionCode(List<String> tabs, String... dependsOn) {
        this.tabs = tabs;
        this.dependsOnNames = List.of(dependsOn);
    }

    /** Workbook tabs the section reads. */
    public List<String> tabs() {
        return tabs;
    }

    /** Sections that must be terminal (and not failed) before this one starts. */
    public List<GdriveImportSectionCode> dependsOn() {
        return dependsOnNames.stream().map(GdriveImportSectionCode::valueOf).toList();
    }

    /** All codes in declaration (display) order. */
    public static List<GdriveImportSectionCode> ordered() {
        return Arrays.asList(values());
    }
}
