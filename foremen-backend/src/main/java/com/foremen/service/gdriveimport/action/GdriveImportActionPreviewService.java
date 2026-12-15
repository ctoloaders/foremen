package com.foremen.service.gdriveimport.action;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import com.foremen.dao.model.GdriveImportMode;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.report.ImportReportBuilder;
import com.foremen.service.gdriveimport.section.DeletePlan;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionProgress;
import com.foremen.service.gdriveimport.section.SectionWriter;

import lombok.extern.slf4j.Slf4j;

/**
 * FOR-05-04c (design C7; Requirements 10.2, 18.2, 18.3) - the read-only preview behind the confirmation
 * dialog. It runs the guard checks of {@link GdriveImportActionService#start} without creating a job and,
 * for the modes that delete first, asks each writer for its {@link DeletePlan}. {@code SectionWriter.delete}
 * only plans (queries and partitions; the deletes sit inside the plan's {@code deleteUnit}), so the plan is
 * read for its {@code toDelete}/{@code kept} counts and never executed.
 */
@Slf4j
@Service
public class GdriveImportActionPreviewService {

    private final GdriveImportActionService actionService;
    private final ObjectProvider<SectionWriter<?>> writers;

    public GdriveImportActionPreviewService(GdriveImportActionService actionService,
                                            ObjectProvider<SectionWriter<?>> writers) {
        this.actionService = actionService;
        this.writers = writers;
    }

    /**
     * One section's verdict.
     *
     * @param refusalCode     the coded error {@code start} would answer, {@code null} when allowed
     * @param blockedBy       dependent sections holding imported data (Requirement 14.2)
     * @param missingUpstream upstream sections that never completed (Requirement 14.3)
     * @param effectiveMode   the mode the section would run with (differs for the Requirement 15.3 downgrade)
     */
    public record SectionPreview(String code, boolean allowed, String refusalCode,
                                 List<String> blockedBy, List<String> missingUpstream, String effectiveMode) {
    }

    /** Counts of a section's delete step. */
    public record DeletionCount(int toDelete, int kept) {
    }

    /**
     * @param activeJob       {@code true} when another job is queued or running (a start would be refused)
     * @param blockedBy       union of the sections blocking any requested section
     * @param missingUpstream union of the missing upstream sections
     * @param deletionCounts  per section, only for {@code IMPORT_AND_REPLACE}/{@code DELETE_IMPORTED}
     */
    public record Preview(String action, boolean activeJob, List<SectionPreview> sections, List<String> blockedBy,
                          List<String> missingUpstream, Map<String, DeletionCount> deletionCounts) {
    }

    public Preview preview(Long userId, Long projectId, GdriveImportMode mode,
                           List<GdriveImportSectionCode> sections) {
        List<GdriveImportSectionCode> targets = actionService.validateRequest(projectId, mode, sections);
        boolean activeJob = actionService.hasActiveJob(projectId);

        List<SectionPreview> verdicts = new java.util.ArrayList<>();
        Set<String> blocked = new LinkedHashSet<>();
        Set<String> missing = new LinkedHashSet<>();
        for (GdriveImportSectionCode section : targets) {
            verdicts.add(verdictOf(projectId, mode, section, blocked, missing));
        }

        Map<String, DeletionCount> counts = new LinkedHashMap<>();
        if (mode.deletesFirst()) {
            Map<GdriveImportSectionCode, SectionWriter<?>> byCode = new EnumMap<>(GdriveImportSectionCode.class);
            writers.orderedStream().forEach(w -> byCode.put(w.code(), w));
            for (GdriveImportSectionCode section : targets) {
                DeletionCount count = countOf(byCode.get(section), userId, projectId);
                if (count != null) {
                    counts.put(section.name(), count);
                }
            }
        }
        return new Preview(mode.name(), activeJob, verdicts, List.copyOf(blocked), List.copyOf(missing), counts);
    }

    private SectionPreview verdictOf(Long projectId, GdriveImportMode mode, GdriveImportSectionCode section,
                                     Set<String> blocked, Set<String> missing) {
        try {
            GdriveImportMode effective = actionService.evaluateSection(projectId, mode, section);
            return new SectionPreview(section.name(), true, null, List.of(), List.of(), effective.name());
        } catch (ForemenApiException e) {
            List<String> related = relatedSections(e);
            List<String> blockedBy = List.of();
            List<String> upstream = List.of();
            if (SectionActionRules.BLOCKED_BY_DEPENDENTS.equals(e.getMessageCode())) {
                blockedBy = related;
                blocked.addAll(related);
            } else if (SectionActionRules.UPSTREAM_MISSING.equals(e.getMessageCode())) {
                upstream = related;
                missing.addAll(related);
            }
            return new SectionPreview(section.name(), false, e.getMessageCode(), blockedBy, upstream, mode.name());
        }
    }

    private static List<String> relatedSections(ForemenApiException e) {
        Object value = e.getParams().get("sections");
        if (value instanceof List<?> list) {
            return list.stream().map(String::valueOf).toList();
        }
        return List.of();
    }

    /** Plan-only: reads {@code toDelete}/{@code kept} and never calls {@code deleteUnit}. */
    private DeletionCount countOf(SectionWriter<?> writer, Long userId, Long projectId) {
        if (writer == null) {
            return null;
        }
        SectionContext context = new SectionContext(null, projectId, userId, null, null,
                new SectionProgress(snapshot -> { }, Integer.MAX_VALUE), new ImportReportBuilder(), () -> false);
        try {
            DeletePlan plan = writer.delete(context);
            return new DeletionCount(plan.toDelete(), plan.kept());
        } catch (RuntimeException e) {
            log.warn("Gdrive section preview: delete plan of {} failed for project {}: {}", writer.code(), projectId,
                    e.toString());
            return null;
        }
    }
}
