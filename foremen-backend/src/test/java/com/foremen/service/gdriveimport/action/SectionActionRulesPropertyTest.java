package com.foremen.service.gdriveimport.action;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.Set;

import com.foremen.dao.model.GdriveImportMode;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Feature: FOR-05-04c, Property 6: the dependent-data refusal fires if and only if at least one dependent
 * section holds imported, unedited data. Property 7: the upstream-missing refusal fires if and only if at
 * least one upstream dependency never completed.
 *
 * <p><b>Validates: Requirements 14.2, 14.3</b>
 */
class SectionActionRulesPropertyTest {

    @Provide
    Arbitrary<GdriveImportSectionCode> sections() {
        return Arbitraries.of(GdriveImportSectionCode.values());
    }

    @Provide
    Arbitrary<Set<GdriveImportSectionCode>> sectionSets() {
        return Arbitraries.of(GdriveImportSectionCode.values()).set()
                .ofMaxSize(GdriveImportSectionCode.values().length)
                .map(s -> s.isEmpty() ? EnumSet.noneOf(GdriveImportSectionCode.class) : EnumSet.copyOf(s));
    }

    @Provide
    Arbitrary<GdriveImportMode> destructiveModes() {
        return Arbitraries.of(GdriveImportMode.values()).filter(GdriveImportMode::deletesFirst);
    }

    @Provide
    Arbitrary<GdriveImportMode> addModes() {
        return Arbitraries.of(GdriveImportMode.IMPORT_ONLY, GdriveImportMode.IMPORT_AND_ADD);
    }

    /** Property 6. */
    @Property
    void dependentRefusalIffDependentHoldsData(
            @ForAll("destructiveModes") GdriveImportMode mode,
            @ForAll("sections") GdriveImportSectionCode section,
            @ForAll("sectionSets") Set<GdriveImportSectionCode> holdingData) {
        boolean expected = GdriveImportSectionCode.ordered().stream()
                .anyMatch(c -> c.dependsOn().contains(section) && holdingData.contains(c));

        SectionActionRules.Verdict v = SectionActionRules.dependents(mode, section, holdingData);

        assertThat(v.refused()).isEqualTo(expected);
        if (expected) {
            assertThat(v.errorCode()).isEqualTo(SectionActionRules.BLOCKED_BY_DEPENDENTS);
            assertThat(v.sections()).allMatch(c -> c.dependsOn().contains(section) && holdingData.contains(c));
        }
    }

    /** Property 7. */
    @Property
    void upstreamRefusalIffUpstreamNeverCompleted(
            @ForAll("addModes") GdriveImportMode mode,
            @ForAll("sections") GdriveImportSectionCode section,
            @ForAll("sectionSets") Set<GdriveImportSectionCode> completed) {
        boolean expected = section.dependsOn().stream().anyMatch(d -> !completed.contains(d));

        SectionActionRules.Verdict v = SectionActionRules.upstream(mode, section, completed);

        assertThat(v.refused()).isEqualTo(expected);
        if (expected) {
            assertThat(v.errorCode()).isEqualTo(SectionActionRules.UPSTREAM_MISSING);
            assertThat(v.sections()).allMatch(d -> section.dependsOn().contains(d) && !completed.contains(d));
        }
    }
}
