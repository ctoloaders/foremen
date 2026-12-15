package com.foremen.service.gdriveimport.action;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import com.foremen.dao.model.GdriveImportMode;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;

/**
 * FOR-05-04c (design A11, C2; Requirements 14.2, 14.3, 15.1-15.3) - the pure decision logic of
 * {@link SectionActionGuard}. Nothing here reads a database; the guard feeds in facts and gets a verdict.
 */
public final class SectionActionRules {

    /** Refusal code: Requirement 15.1/15.2. */
    public static final String OFFER_APPROVED = "error.gdriveImportAction.offerApproved";
    /** Refusal code: Requirement 28.8. */
    public static final String PROJECT_DRAFT = "error.gdriveImportAction.projectDraft";
    /** Refusal code: Requirement 14.2. */
    public static final String BLOCKED_BY_DEPENDENTS = "error.gdriveImportAction.blockedByDependents";
    /** Refusal code: Requirement 14.3. */
    public static final String UPSTREAM_MISSING = "error.gdriveImportAction.upstreamMissing";

    private SectionActionRules() {
    }

    /**
     * Outcome of a check.
     *
     * @param errorCode     {@code null} when the action may proceed
     * @param sections      the blocking dependents or missing upstream sections, in graph order
     * @param effectiveMode the mode the section actually runs with (differs from the requested mode only for
     *                      the Requirement 15.3 downgrade)
     */
    public record Verdict(String errorCode, List<GdriveImportSectionCode> sections, GdriveImportMode effectiveMode) {
        public Verdict {
            sections = sections == null ? List.of() : List.copyOf(sections);
        }

        public boolean refused() {
            return errorCode != null;
        }

        /** {@code true} when {@link #effectiveMode} differs from the requested mode (a {@code mode_override}). */
        public boolean downgraded(GdriveImportMode requested) {
            return !refused() && effectiveMode != requested;
        }

        public static Verdict ok(GdriveImportMode mode) {
            return new Verdict(null, List.of(), mode);
        }

        public static Verdict refuse(String code, GdriveImportMode mode, List<GdriveImportSectionCode> sections) {
            return new Verdict(code, sections, mode);
        }
    }

    /**
     * Requirement 15. While {@code offerLocked} (offer {@code APPROVED} or project {@code ACTIVE}):
     * every {@code OFFER} action is refused; {@code IMPORT_AND_REPLACE}/{@code DELETE_IMPORTED} on
     * {@code ESTIMATE} is refused; {@code IMPORT_ONLY} on {@code ESTIMATE} runs as {@code IMPORT_AND_ADD}.
     * Everything else, and every case when not locked (15.4), passes unchanged.
     */
    public static Verdict offerApproved(GdriveImportMode mode, GdriveImportSectionCode section, boolean offerLocked) {
        if (!offerLocked || mode == null || mode == GdriveImportMode.INITIAL_IMPORT) {
            return Verdict.ok(mode);
        }
        if (section == GdriveImportSectionCode.OFFER) {
            return Verdict.refuse(OFFER_APPROVED, mode, List.of());
        }
        if (section == GdriveImportSectionCode.ESTIMATE) {
            if (mode.deletesFirst()) {
                return Verdict.refuse(OFFER_APPROVED, mode, List.of());
            }
            if (mode == GdriveImportMode.IMPORT_ONLY) {
                return Verdict.ok(GdriveImportMode.IMPORT_AND_ADD);
            }
        }
        return Verdict.ok(mode);
    }

    /**
     * Requirement 28.8 / design H3. While the import project status is {@code DRAFT}, every action on
     * {@code OFFER} or {@code ANNEXES} except {@code DELETE_IMPORTED} is refused: an action does not approve an
     * offer or activate a project. Every other section and every {@code ACTIVE} project passes unchanged.
     */
    public static Verdict draftProject(GdriveImportMode mode, GdriveImportSectionCode section, boolean draft) {
        if (!draft || mode == null || mode == GdriveImportMode.DELETE_IMPORTED
                || mode == GdriveImportMode.INITIAL_IMPORT) {
            return Verdict.ok(mode);
        }
        if (section == GdriveImportSectionCode.OFFER || section == GdriveImportSectionCode.ANNEXES) {
            return Verdict.refuse(PROJECT_DRAFT, mode, List.of());
        }
        return Verdict.ok(mode);
    }

    /** The sections that directly depend on {@code section}, in graph order. */
    public static List<GdriveImportSectionCode> dependentsOf(GdriveImportSectionCode section) {
        return GdriveImportSectionCode.ordered().stream().filter(c -> c.dependsOn().contains(section)).toList();
    }

    /**
     * Requirement 14.2 / A11. Only destructive modes are subject; the refusal fires iff at least one
     * dependent section is in {@code sectionsHoldingData} (imported, unedited rows exist).
     */
    public static Verdict dependents(GdriveImportMode mode, GdriveImportSectionCode section,
                                     Set<GdriveImportSectionCode> sectionsHoldingData) {
        if (mode == null || !mode.deletesFirst()) {
            return Verdict.ok(mode);
        }
        List<GdriveImportSectionCode> blocking = dependentsOf(section).stream()
                .filter(sectionsHoldingData::contains).toList();
        return blocking.isEmpty() ? Verdict.ok(mode) : Verdict.refuse(BLOCKED_BY_DEPENDENTS, mode, blocking);
    }

    /**
     * Requirement 14.3. Only {@code IMPORT_ONLY}/{@code IMPORT_AND_ADD} are subject; the refusal fires iff
     * at least one upstream dependency is not in {@code completedSections}.
     */
    public static Verdict upstream(GdriveImportMode mode, GdriveImportSectionCode section,
                                   Set<GdriveImportSectionCode> completedSections) {
        if (mode != GdriveImportMode.IMPORT_ONLY && mode != GdriveImportMode.IMPORT_AND_ADD) {
            return Verdict.ok(mode);
        }
        List<GdriveImportSectionCode> missing = section.dependsOn().stream()
                .filter(d -> !completedSections.contains(d)).toList();
        return missing.isEmpty() ? Verdict.ok(mode) : Verdict.refuse(UPSTREAM_MISSING, mode, missing);
    }

    /** Parses stored section codes, ignoring unknown values. */
    static Set<GdriveImportSectionCode> parseCodes(Iterable<String> codes) {
        Set<GdriveImportSectionCode> out = EnumSet.noneOf(GdriveImportSectionCode.class);
        for (String c : codes) {
            try {
                out.add(GdriveImportSectionCode.valueOf(c));
            } catch (IllegalArgumentException | NullPointerException ignored) {
                // unknown code: not part of the graph
            }
        }
        return out;
    }
}
