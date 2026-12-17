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
import com.foremen.service.gdriveimport.script.catalog.ScriptCatalogContext;
import com.foremen.service.gdriveimport.report.ReportCodes;
import com.foremen.service.gdriveimport.validate.ValidationResult;
import com.foremen.service.gdriveimport.validate.ValidatorSheets;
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
    private final java.util.Set<ParseGroup> recordedGroups = java.util.concurrent.ConcurrentHashMap.newKeySet();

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
     * FOR-05-04c (task 22.1): the accepted outcome of a reference group (result and validators), from the job
     * cache, without recording anything in this section's report. Throws the cached failure like {@link #parse}.
     */
    public ParseOutcome parseOutcome(ParseGroup group) {
        return parseCache.outcome(group);
    }

    /**
     * FOR-05-04d: the outcome of a reference group for status detection only. Never generates scripts and never
     * calls the AI; throws when the active catalogue scripts do not read the group. Records nothing in the report.
     */
    public ParseOutcome detectOutcome(ParseGroup group) {
        return parseCache.detect(group);
    }
    /**
     * The group this section owns: like {@link #parse} but also records the parse method and the
     * validator results in the section's report (also when the group is not accepted, then the
     * failure is rethrown). Reference groups are read with {@link #parse}.
     */
    public ParseResult parseOwn(ParseGroup group) {
        return parseOwnOutcome(group).result();
    }

    /**
     * FOR-05-04c (Requirement 24.2): like {@link #parseOwn} but returns the whole outcome, so a writer can read
     * its {@code decision} request. The parse method, validators and script version are recorded in the report
     * once per group, so calling this from {@code precheck} and again from {@code parse} adds nothing twice.
     */
    public ParseOutcome parseOwnOutcome(ParseGroup group) {
        try {
            ParseOutcome outcome = parseCache.outcome(group);
            if (recordedGroups.add(group)) {
                parseMethod(outcome.parseMethod());
                recordValidators(outcome.validators());
                recordScriptVersion(group);
            }
            return outcome;
        } catch (GroupParseFailedException e) {
            if (recordedGroups.add(group)) {
                parseMethod(e.parseMethod());
                recordValidators(e.validators());
                recordScriptVersion(group);
            }
            throw e;
        }
    }

    /** FOR-05-04c (Requirement 8): the script version the runner reported for the group on this thread. */
    private void recordScriptVersion(ParseGroup group) {
        ScriptCatalogContext.VersionUsage u = ScriptCatalogContext.usageOf(group.code());
        if (u != null) {
            report.scriptVersion(group.code(), u.versionId(), u.versionNo(), u.attemptsTried(),
                    u.generatedVersionId(), u.generatedVersionNo(), u.generationOutcome());
        }
    }

    /** Validator code of the money checks a resolved {@code ESTIMATE_TOTAL} decision covers (Requirement 25.5d). */
    private static final java.util.Set<String> ESTIMATE_TOTAL_VALIDATORS =
            java.util.Set.of("ofertaVsSumaTotal", "ofertaVsSumaCategories");
    /** Validator code the resolved {@code FLOOR_AREA} decision covers (Requirement 25.10c). */
    private static final String FLOOR_AREA_VALIDATOR = "wymiaryFloorSum";
    /** {@code messageCode} of a validator result the user accepted through a decision. */
    public static final String DECIDED_BY_USER = "decidedByUser";

    /** Resolved decisions of the job: decision code to chosen candidate code. */
    private final Map<String, String> decidedCodes = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * FOR-05-04c (Requirements 25.5d, 25.10c): a writer reports the resolved decision it found, before it parses
     * its group, so {@link #recordValidators} records the covered validator results as {@code decidedByUser}.
     */
    public void decided(String decisionCode, String chosenCode) {
        if (decisionCode != null) {
            decidedCodes.put(decisionCode, chosenCode == null ? "" : chosenCode);
        }
    }

    /** A mismatching result of a validator covered by a resolved decision becomes {@code WARN}/{@code decidedByUser}. */
    private ValidationResult applyDecision(ValidationResult r) {
        String decisionCode = ESTIMATE_TOTAL_VALIDATORS.contains(r.code()) ? "ESTIMATE_TOTAL"
                : FLOOR_AREA_VALIDATOR.equals(r.code()) ? "FLOOR_AREA" : null;
        if (decisionCode == null || !decidedCodes.containsKey(decisionCode)
                || r.status() == com.foremen.service.gdriveimport.validate.ValidationStatus.PASS
                || r.mismatches().isEmpty()) {
            return r;
        }
        return new ValidationResult(r.code(), com.foremen.service.gdriveimport.validate.ValidationStatus.WARN,
                DECIDED_BY_USER, r.mismatches());
    }

    private void recordValidators(List<ValidationResult> results) {
        for (ValidationResult original : results) {
            ValidationResult r = applyDecision(original);
            ValidationResult.Mismatch first = r.mismatches().isEmpty() ? null : r.mismatches().get(0);
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("messageCode", r.messageCode());
            if (DECIDED_BY_USER.equals(r.messageCode())) {
                String chosen = decidedCodes.get(ESTIMATE_TOTAL_VALIDATORS.contains(r.code())
                        ? "ESTIMATE_TOTAL" : "FLOOR_AREA");
                params.put("chosenCode", chosen);
            }
            if (!r.mismatches().isEmpty()) {
                params.put("mismatches", r.mismatches().size());
                params.put("subject", first.subject());
                if (first.row() != null) {
                    params.put("row", first.row());
                }
            }
            report.validator(r.code(), r.status().name(), first == null ? null : first.expected(),
                    first == null ? null : first.actual(), params);
            if (r.minorDeviation()) {
                for (ValidationResult.Mismatch m : r.mismatches()) {
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("validator", r.code());
                    entry.put("subject", m.subject());
                    entry.put("expected", m.expected());
                    entry.put("actual", m.actual());
                    entry.put("difference", m.difference());
                    entry.put("amount", m.difference().abs());
                    if (r.categoryOnly()) {
                        entry.put("categoryOnly", true);
                    }
                    report.entry(ReportCodes.VALIDATOR_MINOR_DEVIATION, ValidatorSheets.sheetOf(r.code()),
                            m.row() == null ? 0 : m.row(), entry);
                }
            }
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

    /** FOR-05-04d: stops a parse loop at once when the job is cancelled. */
    public void throwIfCancelled() {
        if (isCancelled()) {
            throw new JobCancelledException();
        }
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
