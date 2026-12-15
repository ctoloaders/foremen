package com.foremen.service.gdriveimport;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.foremen.dao.model.DecisionEntity;
import com.foremen.dao.model.DecisionStatus;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.GdriveImportSectionEntity;
import com.foremen.service.gdriveimport.GdriveImportService.JobSnapshot;

/**
 * FOR-05-04b (Requirements 14.2, 21.4, 22.8; design B6) - maps a {@link JobSnapshot} to the DTOs of the
 * API: {@code GdriveImportJobDto} and {@code ImportReportDto}. The section part and the review are stored
 * as JSON by the report writer and passed through in their stored shape.
 */
public final class GdriveImportDtoMapper {

    private GdriveImportDtoMapper() {
    }

    /** {@code secondary} counter of a section, for example files copied. */
    public record SecondaryDto(String code, Integer done, Integer total) {
    }

    /** {@code GdriveImportSectionDto}; {@code total} and {@code remaining} are null while unknown. */
    public record SectionDto(String code, List<String> tabs, String status, String stage, Integer total,
                             int done, Integer remaining, int succeeded, int warned, int skipped, int failed,
                             SecondaryDto secondary, String parseMethod, String failureCode,
                             LocalDateTime startedAt, LocalDateTime finishedAt, List<String> dependsOn,
                             Integer scriptVersionNo, Integer attemptsTried, GeneratedVersionDto generatedVersion) {
    }

    /** FOR-05-04c (Requirement 8.2): the version generated during the run and what became of it. */
    public record GeneratedVersionDto(Integer versionNo, String outcome) {
    }

    /** {@code overall} of the job DTO. */
    public record OverallDto(int sectionsDone, int sectionsTotal) {
    }

    /** {@code GdriveImportJobDto}. */
    public record JobDto(Long id, Long projectId, String status, String fileName, LocalDateTime startedAt,
                         LocalDateTime finishedAt, String failureCode, OverallDto overall,
                         List<SectionDto> sections, String projectStatus, String projectStatusSource,
                         List<DecisionDto> pendingDecisions, List<DecisionDto> resolvedDecisions) {
    }

    /**
     * FOR-05-04c (Requirement 25.1) - a decision of the job. The {@code chosen*}, {@code resolvedBy},
     * {@code resolvedAt} and {@code resolutionMethod} fields are null while it is pending.
     */
    public record DecisionDto(Long id, String code, String section, String unit, String status,
                              List<Map<String, Object>> candidates, Map<String, Object> details,
                              String recommendedCode, Instant createdAt, String chosenCode,
                              BigDecimal chosenValue, Long resolvedBy, Instant resolvedAt,
                              String resolutionMethod) {
    }

    /** Section of the report: the section DTO fields plus the stored part. */
    public record ReportSectionDto(String code, List<String> tabs, String status, String stage, Integer total,
                                   int done, Integer remaining, int succeeded, int warned, int skipped,
                                   int failed, SecondaryDto secondary, String parseMethod, String failureCode,
                                   LocalDateTime startedAt, LocalDateTime finishedAt, List<String> dependsOn,
                                   Integer scriptVersionNo, Integer attemptsTried,
                                   GeneratedVersionDto generatedVersion,
                                   List<Object> validators, List<Object> checkpoints,
                                   Map<String, Object> lists) {
    }

    /** {@code ImportReportDto}; {@code review} is null while the job runs. */
    public record ReportDto(Long jobId, Long projectId, String fileName, List<ReportSectionDto> sections,
                            Map<String, Object> review, List<DecisionDto> pendingDecisions,
                            List<DecisionDto> resolvedDecisions) {
    }

    public static JobDto toJob(JobSnapshot snapshot) {
        GdriveImportJobEntity job = snapshot.job();
        List<SectionDto> sections = snapshot.sections().stream().map(GdriveImportDtoMapper::toSection).toList();
        int done = (int) snapshot.sections().stream().filter(s -> isTerminal(s)).count();
        return new JobDto(job.getId(), job.getProjectId(), job.getStatus().name(), job.getFileName(),
                job.getStartedAt(), job.getFinishedAt(), job.getFailureCode(),
                new OverallDto(done, sections.size()), sections, job.getImportProjectStatus(),
                job.getProjectStatusSource(), decisions(snapshot, DecisionStatus.PENDING),
                decisions(snapshot, DecisionStatus.RESOLVED));
    }

    private static List<DecisionDto> decisions(JobSnapshot snapshot, DecisionStatus status) {
        return snapshot.decisions().stream().filter(d -> d.getStatus() == status)
                .map(GdriveImportDtoMapper::toDecision).toList();
    }

    public static DecisionDto toDecision(DecisionEntity d) {
        boolean resolved = d.getStatus() == DecisionStatus.RESOLVED;
        return new DecisionDto(d.getId(), d.getDecisionCode(), d.getSectionCode(), d.getUnit(),
                d.getStatus().name(), d.getCandidates() == null ? List.of() : d.getCandidates(), d.getDetails(),
                d.getRecommendedCode(), d.getCreatedAt(), resolved ? d.getChosenCode() : null,
                resolved ? d.getChosenValue() : null, resolved ? d.getResolvedById() : null,
                resolved ? d.getResolvedAt() : null, resolved ? d.getResolutionMethod() : null);
    }

    public static ReportDto toReport(JobSnapshot snapshot) {
        GdriveImportJobEntity job = snapshot.job();
        List<ReportSectionDto> sections = new ArrayList<>();
        for (GdriveImportSectionEntity e : snapshot.sections()) {
            SectionDto s = toSection(e);
            Map<String, Object> part = e.getPart() == null ? Map.of() : e.getPart();
            sections.add(new ReportSectionDto(s.code(), s.tabs(), s.status(), s.stage(), s.total(), s.done(),
                    s.remaining(), s.succeeded(), s.warned(), s.skipped(), s.failed(), s.secondary(),
                    s.parseMethod(), s.failureCode(), s.startedAt(), s.finishedAt(), s.dependsOn(),
                    s.scriptVersionNo(), s.attemptsTried(), s.generatedVersion(),
                    list(part.get("validators")), list(part.get("checkpoints")), map(part.get("lists"))));
        }
        Object review = job.getReport() == null ? null : job.getReport().get("review");
        return new ReportDto(job.getId(), job.getProjectId(), job.getFileName(), sections, mapOrNull(review),
                decisions(snapshot, DecisionStatus.PENDING), decisions(snapshot, DecisionStatus.RESOLVED));
    }

    static SectionDto toSection(GdriveImportSectionEntity e) {
        GdriveImportSectionCode code = codeOf(e.getCode());
        List<String> tabs = code == null ? List.of() : code.tabs();
        List<String> dependsOn = code == null ? List.of()
                : code.dependsOn().stream().map(Enum::name).toList();
        Integer total = e.getTotal();
        Integer remaining = total == null ? null : Math.max(0, total - e.getDone());
        SecondaryDto secondary = e.getSecondaryCode() == null ? null
                : new SecondaryDto(e.getSecondaryCode(), e.getSecondaryDone() == null ? 0 : e.getSecondaryDone(),
                        e.getSecondaryTotal());
        Map<String, Object> sv = e.getPart() == null ? Map.of() : map(e.getPart().get("scriptVersion"));
        Integer attempts = e.getAttemptsTried() != null ? e.getAttemptsTried() : intOrNull(sv.get("attemptsTried"));
        GeneratedVersionDto generated = sv.get("generatedVersionId") == null ? null
                : new GeneratedVersionDto(intOrNull(sv.get("generatedVersionNo")),
                        sv.get("generationOutcome") == null ? null : sv.get("generationOutcome").toString());
        return new SectionDto(e.getCode(), tabs, e.getStatus().name(), e.getStage().name(), total, e.getDone(),
                remaining, e.getSucceeded(), e.getWarned(), e.getSkipped(), e.getFailed(), secondary,
                e.getParseMethod(), e.getFailureCode(), e.getStartedAt(), e.getFinishedAt(), dependsOn,
                intOrNull(sv.get("versionNo")), attempts, generated);
    }

    private static Integer intOrNull(Object o) {
        return o instanceof Number n ? Integer.valueOf(n.intValue()) : null;
    }

    private static boolean isTerminal(GdriveImportSectionEntity s) {
        return s.getStatus().isTerminal();
    }

    private static GdriveImportSectionCode codeOf(String code) {
        try {
            return GdriveImportSectionCode.valueOf(code);
        } catch (IllegalArgumentException | NullPointerException e) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object o) {
        return o instanceof List<?> l ? (List<Object>) l : List.of();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return o instanceof Map<?, ?> m ? (Map<String, Object>) m : new LinkedHashMap<>();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> mapOrNull(Object o) {
        return o instanceof Map<?, ?> m ? (Map<String, Object>) m : null;
    }
}
