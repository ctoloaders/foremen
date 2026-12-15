package com.foremen.service.gdriveimport.section;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

import com.foremen.dao.model.RoomEntity;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Tag;

/**
 * Property 3 (FOR-05-04c): The import tag, once set, is never changed by a later update.
 *
 * <p>For any record tagged through {@link ImportTagger} with a job id and section code, any sequence of later
 * field updates (and repeated tagging attempts with other values) leaves the tag equal to the values set at
 * creation.
 *
 * <p>Feature: FOR-05-04c-gdrive-import-scripts-and-section-actions, Property 3
 *
 * <p><b>Validates: Requirements 12.1, 12.2</b>
 */
@Tag("Feature: FOR-05-04c-gdrive-import-scripts-and-section-actions, Property 3")
class ImportTaggerPropertyTest {

    /** One field update applied to a room after it was tagged. */
    private record Update(String label, int sortOrder, Integer doors, BigDecimal height) {
    }

    @Provide
    Arbitrary<GdriveImportSectionCode> sections() {
        return Arbitraries.of(GdriveImportSectionCode.values());
    }

    @Provide
    Arbitrary<List<Update>> updates() {
        Arbitrary<Update> update = Arbitraries.strings().ofMaxLength(30).injectNull(0.2).flatMap(label ->
                Arbitraries.integers().between(0, 1000).flatMap(order ->
                        Arbitraries.integers().between(0, 10).injectNull(0.3).flatMap(doors ->
                                Arbitraries.bigDecimals().between(BigDecimal.ZERO, new BigDecimal("9999.99"))
                                        .ofScale(2).injectNull(0.3)
                                        .map(h -> new Update(label, order, doors, h)))));
        return update.list().ofMinSize(0).ofMaxSize(10);
    }

    @Property(tries = 200)
    void tagSurvivesLaterUpdatesAndRetagging(@ForAll("sections") GdriveImportSectionCode section,
            @ForAll("sections") GdriveImportSectionCode otherSection,
            @ForAll("updates") List<Update> updates,
            @ForAll long jobId, @ForAll long otherJobId) {
        RoomEntity room = ImportTagger.tag(new RoomEntity(), jobId, section);

        for (Update u : updates) {
            room.setLabel(u.label());
            room.setSortOrder(u.sortOrder());
            room.setDoorCount(u.doors());
            room.setCeilingHeight(u.height());
            ImportTagger.tag(room, otherJobId, otherSection);

            assertThat(room.getImportJobId()).isEqualTo(jobId);
            assertThat(room.getImportSectionCode()).isEqualTo(section.name());
        }

        assertThat(room.getImportJobId()).isEqualTo(jobId);
        assertThat(room.getImportSectionCode()).isEqualTo(section.name());
    }
}
