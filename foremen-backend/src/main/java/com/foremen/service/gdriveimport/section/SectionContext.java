package com.foremen.service.gdriveimport.section;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

import com.foremen.service.gdriveimport.parse.GroupParseFailedException;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseOutcome;
import com.foremen.service.gdriveimport.parse.ParseResult;
import com.foremen.service.gdriveimport.validate.ValidationResult;
import com.foremen.service.gdriveimport.report.ImportReportBuilder;

/** FOR-05-04b (design B2) - what a section writer may use while its task runs. */
public class SectionContext {

    private final Long jobId;
    private final Long projectId;
    private final Long userId;
    private final Path workbook;
    private final ParseCache parseCache;
    private final SectionProgress progress;
    private final ImportReportBuilder report;
    private final BooleanSupplier cancelled;
    private volatile String parseMethod;

    public SectionContext(Long jobId, Long projectId, Long userId, Path workbook, ParseCache parseCache,
                          SectionProgress progress, ImportReportBuilder report, BooleanSupplier cancelled) {
        this.jobId = jobId;
        this.projectId = projectId;
        this.userId = userId;
        this.workbook = workbook;
        this.parseCache = parseCache;
        this.progress = progress;
        this.report = report;
        this.cancelled = cancelled;
    }

    public Long jobId() {
        return jobId;
    }

    public Long projectId() {
        return projectId;
    }

    public Long userId() {
        return userId;
    }

    public Path workbook() {
        return workbook;
    }

    /** The parsed group, from the job cache (one script run per group per job). */
    public ParseResult parse(ParseGroup group) {
        return parseCache.get(group);
    }

    /**
     * The group this section owns: like {@link #parse} but also records the parse method and the
     * validator results in the section's report (also when the group is not accepted, then the
     * failure is rethrown). Reference groups are read with {@link #parse}.
     */
    public ParseResult parseOwn(ParseGroup group) {
        try {
            ParseOutcome outcome = parseCache.outcome(group);
            parseMethod(outcome.parseMethod());
            recordValidators(outcome.validators());
            return outcome.result();
        } catch (GroupParseFailedException e) {
            parseMethod(e.parseMethod());
            recordValidators(e.validators());
            throw e;
        }
    }

    private void recordValidators(List<ValidationResult> results) {
        for (ValidationResult r : results) {
            ValidationResult.Mismatch first = r.mismatches().isEmpty() ? null : r.mismatches().get(0);
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("messageCode", r.messageCode());
            if (!r.mismatches().isEmpty()) {
                params.put("mismatches", r.mismatches().size());
                params.put("subject", first.subject());
                if (first.row() != null) {
                    params.put("row", first.row());
                }
            }
            report.validator(r.code(), r.status().name(), first == null ? null : first.expected(),
                    first == null ? null : first.actual(), params);
        }
    }

    /** Counters; a writer uses it for the secondary counter. */
    public SectionProgress progress() {
        return progress;
    }

    /** The report part of this section (validators, lists); checkpoints are added by the task. */
    public ImportReportBuilder report() {
        return report;
    }

    /** {@code true} once the job's cancel flag is set. */
    public boolean isCancelled() {
        return cancelled.getAsBoolean();
    }

    /** {@code SCRIPT} or {@code AI}; stored on the section row. */
    public String parseMethod() {
        return parseMethod;
    }

    public void parseMethod(String value) {
        this.parseMethod = value;
        report.parseMethod(value);
    }
}
