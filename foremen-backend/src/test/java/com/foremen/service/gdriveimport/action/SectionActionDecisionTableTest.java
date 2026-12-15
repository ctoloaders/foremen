package com.foremen.service.gdriveimport.action;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.foremen.dao.GdriveImportSectionDao;
import com.foremen.dao.OfferDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.model.GdriveImportMode;
import com.foremen.dao.model.OfferEntity;
import com.foremen.dao.model.OfferStatus;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectStatus;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.action.SectionActionRules.Verdict;

import static com.foremen.dao.model.GdriveImportMode.DELETE_IMPORTED;
import static com.foremen.dao.model.GdriveImportMode.IMPORT_AND_ADD;
import static com.foremen.dao.model.GdriveImportMode.IMPORT_AND_REPLACE;
import static com.foremen.dao.model.GdriveImportMode.IMPORT_ONLY;
import static com.foremen.dao.model.GdriveImportMode.INITIAL_IMPORT;
import static com.foremen.service.gdriveimport.GdriveImportSectionCode.ESTIMATE;
import static com.foremen.service.gdriveimport.GdriveImportSectionCode.OFFER;

/**
 * FOR-05-04c task 12.3 - example tests of the Requirement 15 decision table: 5 modes x
 * {ESTIMATE, OFFER} x {locked, not locked}.
 *
 * <p><b>Validates: Requirements 15.1, 15.2, 15.3</b>
 */
class SectionActionDecisionTableTest {

    private static final long PROJECT_ID = 7L;

    /** Expected outcome: {@code null} effective mode means refused. */
    private static GdriveImportMode expected(GdriveImportMode mode, GdriveImportSectionCode section, boolean locked) {
        if (!locked || mode == INITIAL_IMPORT) {
            return mode;
        }
        if (section == OFFER) {
            return null;
        }
        return switch (mode) {
            case IMPORT_AND_REPLACE, DELETE_IMPORTED -> null;
            case IMPORT_ONLY -> IMPORT_AND_ADD;
            default -> mode;
        };
    }

    private static void assertVerdict(Verdict v, GdriveImportMode requested, GdriveImportMode expected, String label) {
        if (expected == null) {
            assertThat(v.refused()).as(label).isTrue();
            assertThat(v.errorCode()).as(label).isEqualTo(SectionActionRules.OFFER_APPROVED);
            assertThat(v.errorCode()).isEqualTo("error.gdriveImportAction.offerApproved");
        } else {
            assertThat(v.refused()).as(label).isFalse();
            assertThat(v.effectiveMode()).as(label).isEqualTo(expected);
            assertThat(v.downgraded(requested)).as(label).isEqualTo(expected != requested);
        }
    }

    @Test
    void rules_coverEveryModeSectionAndLockCombination() {
        int combos = 0;
        for (GdriveImportMode mode : GdriveImportMode.values()) {
            for (GdriveImportSectionCode section : List.of(ESTIMATE, OFFER)) {
                for (boolean locked : new boolean[] {true, false}) {
                    Verdict v = SectionActionRules.offerApproved(mode, section, locked);
                    assertVerdict(v, mode, expected(mode, section, locked),
                            mode + "/" + section + "/locked=" + locked);
                    combos++;
                }
            }
        }
        assertThat(combos).isEqualTo(20);
    }

    @Test
    void rules_lockedEstimateTable() {
        assertThat(SectionActionRules.offerApproved(IMPORT_AND_REPLACE, ESTIMATE, true).refused()).isTrue();
        assertThat(SectionActionRules.offerApproved(DELETE_IMPORTED, ESTIMATE, true).refused()).isTrue();
        assertThat(SectionActionRules.offerApproved(IMPORT_AND_ADD, ESTIMATE, true).effectiveMode())
                .isEqualTo(IMPORT_AND_ADD);
        Verdict only = SectionActionRules.offerApproved(IMPORT_ONLY, ESTIMATE, true);
        assertThat(only.refused()).isFalse();
        assertThat(only.effectiveMode()).isEqualTo(IMPORT_AND_ADD);
        assertThat(only.downgraded(IMPORT_ONLY)).isTrue();
    }

    @Test
    void rules_lockedOfferRefusesEveryActionMode() {
        for (GdriveImportMode mode : List.of(IMPORT_ONLY, IMPORT_AND_ADD, IMPORT_AND_REPLACE, DELETE_IMPORTED)) {
            assertThat(SectionActionRules.offerApproved(mode, OFFER, true).errorCode())
                    .as(mode.name()).isEqualTo(SectionActionRules.OFFER_APPROVED);
        }
    }

    @Test
    void rules_unlockedPassesEverythingUnchanged() {
        for (GdriveImportMode mode : GdriveImportMode.values()) {
            for (GdriveImportSectionCode section : List.of(ESTIMATE, OFFER)) {
                Verdict v = SectionActionRules.offerApproved(mode, section, false);
                assertThat(v.refused()).isFalse();
                assertThat(v.effectiveMode()).isEqualTo(mode);
            }
        }
    }

    // ---- SectionActionGuard.checkOfferApproved with mocked DAOs ----

    private enum Lock { NONE, OFFER_APPROVED, PROJECT_ACTIVE }

    private static SectionActionGuard guard(Lock lock) {
        OfferDao offerDao = mock(OfferDao.class);
        ProjectDao projectDao = mock(ProjectDao.class);
        OfferEntity offer = new OfferEntity();
        offer.setStatus(lock == Lock.OFFER_APPROVED ? OfferStatus.APPROVED : OfferStatus.DRAFT);
        when(offerDao.findByProjectIdOrderByIdAsc(PROJECT_ID)).thenReturn(List.of(offer));
        ProjectEntity project = new ProjectEntity();
        project.setStatus(lock == Lock.PROJECT_ACTIVE ? ProjectStatus.ACTIVE : ProjectStatus.DRAFT);
        when(projectDao.findById(PROJECT_ID)).thenReturn(Optional.of(project));
        return new SectionActionGuard(offerDao, projectDao, mock(GdriveImportSectionDao.class),
                mock(ImportedDataProbe.class));
    }

    @Test
    void guard_coversEveryModeSectionAndLockCombination() {
        for (Lock lock : Lock.values()) {
            SectionActionGuard guard = guard(lock);
            boolean locked = lock != Lock.NONE;
            for (GdriveImportMode mode : GdriveImportMode.values()) {
                for (GdriveImportSectionCode section : List.of(ESTIMATE, OFFER)) {
                    Verdict v = guard.checkOfferApproved(PROJECT_ID, mode, section);
                    assertVerdict(v, mode, expected(mode, section, locked),
                            lock + "/" + mode + "/" + section);
                }
            }
        }
    }

    @Test
    void guard_missingProjectAndNoOffersIsNotLocked() {
        OfferDao offerDao = mock(OfferDao.class);
        ProjectDao projectDao = mock(ProjectDao.class);
        when(offerDao.findByProjectIdOrderByIdAsc(PROJECT_ID)).thenReturn(List.of());
        when(projectDao.findById(PROJECT_ID)).thenReturn(Optional.empty());
        SectionActionGuard guard = new SectionActionGuard(offerDao, projectDao,
                mock(GdriveImportSectionDao.class), mock(ImportedDataProbe.class));
        assertThat(guard.checkOfferApproved(PROJECT_ID, IMPORT_AND_REPLACE, OFFER).refused()).isFalse();
    }

    @Test
    void guard_nonEstimateOfferSectionIsNeverSubjectToRule() {
        SectionActionGuard guard = guard(Lock.OFFER_APPROVED);
        Verdict v = guard.checkOfferApproved(PROJECT_ID, DELETE_IMPORTED, GdriveImportSectionCode.ROOMS);
        assertThat(v.refused()).isFalse();
        assertThat(v.effectiveMode()).isEqualTo(DELETE_IMPORTED);
    }
}
