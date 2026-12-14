package com.foremen.service.gdriveimport;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
                             LocalDateTime startedAt, LocalDateTime finishedAt, List<String> dependsOn) {
    }

    /** {@code overall} of the job DTO. */
    public record OverallDto(int sectionsDone, int sectionsTotal) {
    }

    /** {@code GdriveImportJobDto}. */
    public record JobDto(Long id, Long projectId, String status, String fileName, LocalDateTime startedAt,
                         LocalDateTime finishedAt, String failureCode, OverallDto overall,
                         List<SectionDto> sections) {
    }

    /** Section of the report: the section DTO fields plus the stored part. */
    public record ReportSectionDto(String code, List<String> tabs, String status, String stage, Integer total,
                                   int done, Integer remaining, int succeeded, int warned, int skipped,
                                   int failed, SecondaryDto secondary, String parseMethod, String failureCode,
                                   LocalDateTime startedAt, LocalDateTime finishedAt, List<String> dependsOn,
                                   List<Object> validators, List<Object> checkpoints,
                                   Map<String, Object> lists) {
    }

    /** {@code ImportReportDto}; {@code review} is null while the job runs. */
    public record ReportDto(Long jobId, Long projectId, String fileName, List<ReportSectionDto> sections,
                            Map<String, Object> review) {
    }

    public static JobDto toJob(JobSnapshot snapshot) {
        GdriveImportJobEntity job = snapshot.job();
        List<SectionDto> sections = snapshot.sections().stream().map(GdriveImportDtoMapper::toSection).toList();
        int done = (int) snapshot.sections().stream().filter(s -> isTerminal(s)).count();
        return new JobDto(job.getId(), job.getProjectId(), job.getStatus().name(), job.getFileName(),
                job.getStartedAt(), job.getFinishedAt(), job.getFailureCode(),
                new OverallDto(done, sections.size()), sections);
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
                    list(part.get("validators")), list(part.get("checkpoints")), map(part.get("lists"))));
        }
        Object review = job.getReport() == null ? null : job.getReport().get("review");
        return new ReportDto(job.getId(), job.getProjectId(), job.getFileName(), sections, mapOrNull(review));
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
        return new SectionDto(e.getCode(), tabs, e.getStatus().name(), e.getStage().name(), total, e.getDone(),
                remaining, e.getSucceeded(), e.getWarned(), e.getSkipped(), e.getFailed(), secondary,
                e.getParseMethod(), e.getFailureCode(), e.getStartedAt(), e.getFinishedAt(), dependsOn);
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
