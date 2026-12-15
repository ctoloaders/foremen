package com.foremen.service.gdriveimport.section;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.foremen.dao.model.RoomEntity;
import com.foremen.dao.model.WorkReportEntity;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;

/** FOR-05-04c task 7.2 (Requirements 12.1, 12.2). */
class ImportTaggerTest {

    @Test
    void tagSetsJobAndSectionCode() {
        RoomEntity room = ImportTagger.tag(new RoomEntity(), 42L, GdriveImportSectionCode.ROOMS);

        assertThat(room.getImportJobId()).isEqualTo(42L);
        assertThat(room.getImportSectionCode()).isEqualTo("ROOMS");
    }

    @Test
    void tagIsWriteOnce() {
        WorkReportEntity report = new WorkReportEntity();
        ImportTagger.tag(report, 1L, GdriveImportSectionCode.ROOMS);
        ImportTagger.tag(report, 2L, GdriveImportSectionCode.ESTIMATE);

        assertThat(report.getImportJobId()).isEqualTo(1L);
        assertThat(report.getImportSectionCode()).isEqualTo("ROOMS");
    }

    @Test
    void untaggedRecordKeepsNulls() {
        assertThat(new RoomEntity().getImportJobId()).isNull();
        assertThat(new RoomEntity().getImportSectionCode()).isNull();
    }

    @Test
    void missingJobIsRejected() {
        assertThatThrownBy(() -> ImportTagger.tag(new RoomEntity(), (Long) null, GdriveImportSectionCode.ROOMS))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
