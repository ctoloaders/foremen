package com.foremen.service.gdriveimport.action;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.foremen.dao.GdriveImportSectionDao;
import com.foremen.dao.OfferDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.model.GdriveImportMode;
import com.foremen.dao.model.GdriveImportSectionStatus;
import com.foremen.dao.model.OfferStatus;
import com.foremen.dao.model.ProjectStatus;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.action.SectionActionRules.Verdict;
import com.foremen.service.gdriveimport.status.ImportProjectStatus;
import com.foremen.service.gdriveimport.status.ImportProjectStatusResolver;

/**
 * FOR-05-04c (design C2, A11; Requirements 14.2, 14.3, 15) - gathers the project facts and delegates the
 * decision to the pure {@link SectionActionRules}. Each check returns a {@link Verdict}; a refusal carries
 * the coded error and, where relevant, the blocking or missing sections.
 */
@Service
public class SectionActionGuard {

    private static final Set<GdriveImportSectionStatus> COMPLETED = EnumSet.of(
            GdriveImportSectionStatus.COMPLETED, GdriveImportSectionStatus.COMPLETED_WITH_WARNINGS);

    private final OfferDao offerDao;
    private final ProjectDao projectDao;
    private final GdriveImportSectionDao sectionDao;
    private final ImportedDataProbe probe;

    public SectionActionGuard(OfferDao offerDao, ProjectDao projectDao, GdriveImportSectionDao sectionDao,
                              ImportedDataProbe probe) {
        this.offerDao = offerDao;
        this.projectDao = projectDao;
        this.sectionDao = sectionDao;
        this.probe = probe;
    }

    /** Requirement 15: approved-offer / active-project rule, including the ESTIMATE downgrade. */
    public Verdict checkOfferApproved(Long projectId, GdriveImportMode mode, GdriveImportSectionCode section) {
        if (section != GdriveImportSectionCode.ESTIMATE && section != GdriveImportSectionCode.OFFER) {
            return Verdict.ok(mode);
        }
        return SectionActionRules.offerApproved(mode, section, offerLocked(projectId));
    }

    /**
     * Requirement 28.8: reads the current project status for each request (an action job takes its import
     * status from the project, design H2) and refuses every action but {@code DELETE_IMPORTED} on
     * {@code OFFER} and {@code ANNEXES} of a {@code DRAFT} project.
     */
    public Verdict checkDraftProject(Long projectId, GdriveImportMode mode, GdriveImportSectionCode section) {
        if (section != GdriveImportSectionCode.OFFER && section != GdriveImportSectionCode.ANNEXES) {
            return Verdict.ok(mode);
        }
        boolean draft = projectDao.findById(projectId)
                .map(p -> ImportProjectStatusResolver.fromProjectStatus(p.getStatus())
                        == ImportProjectStatus.DRAFT)
                .orElse(false);
        return SectionActionRules.draftProject(mode, section, draft);
    }

    /** Requirement 14.2 / A11: refuses a destructive action while a dependent section holds imported data. */
    public Verdict checkDependents(Long projectId, GdriveImportMode mode, GdriveImportSectionCode section) {
        if (mode == null || !mode.deletesFirst()) {
            return Verdict.ok(mode);
        }
        Set<GdriveImportSectionCode> holding = EnumSet.noneOf(GdriveImportSectionCode.class);
        for (GdriveImportSectionCode dependent : SectionActionRules.dependentsOf(section)) {
            if (probe.hasUneditedImportedRows(projectId, dependent)) {
                holding.add(dependent);
            }
        }
        return SectionActionRules.dependents(mode, section, holding);
    }

    /** Requirement 14.3: every upstream dependency has a terminal completed row in some job of the project. */
    public Verdict checkUpstream(Long projectId, GdriveImportMode mode, GdriveImportSectionCode section) {
        if ((mode != GdriveImportMode.IMPORT_ONLY && mode != GdriveImportMode.IMPORT_AND_ADD)
                || section.dependsOn().isEmpty()) {
            return Verdict.ok(mode);
        }
        List<String> codes = sectionDao.findCodesByProjectIdAndStatusIn(projectId, COMPLETED);
        return SectionActionRules.upstream(mode, section, SectionActionRules.parseCodes(codes));
    }

    private boolean offerLocked(Long projectId) {
        boolean approved = offerDao.findByProjectIdOrderByIdAsc(projectId).stream()
                .anyMatch(o -> o.getStatus() == OfferStatus.APPROVED);
        return approved || projectDao.findById(projectId)
                .map(p -> p.getStatus() == ProjectStatus.ACTIVE).orElse(false);
    }
}
