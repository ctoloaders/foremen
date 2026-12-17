package com.foremen.service.gdriveimport.script.catalog;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.stereotype.Component;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.dao.ScriptVersionDao;
import com.foremen.dao.model.ScriptVersionEntity;
import com.foremen.dao.model.ScriptVersionOrigin;
import com.foremen.dao.model.ScriptVersionStatus;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel;
import com.foremen.service.gdriveimport.parse.ParseResult;
import com.foremen.service.gdriveimport.parse.SheetParseOrchestrator;
import com.foremen.service.gdriveimport.script.ScriptRunException;
import com.foremen.service.gdriveimport.script.ScriptRunner;
import com.foremen.service.gdriveimport.script.ScriptStaticCheck;
import com.foremen.service.gdriveimport.section.JobCancelledException;
import com.foremen.service.gdriveimport.section.ParseCache;
import com.foremen.service.gdriveimport.validate.Tolerances;
import com.foremen.service.gdriveimport.validate.ValidationContext;
import com.foremen.service.gdriveimport.validate.ValidationResult;
import com.foremen.service.gdriveimport.validate.Validators;

import lombok.extern.slf4j.Slf4j;

/**
 * FOR-05-04c (design A3, B3, B3a; Requirements 2, 3, 9) - the script step of
 * {@link SheetParseOrchestrator}: {@link #run(ParseGroup, Path)} has the shape of the orchestrator's
 * {@code BiFunction<ParseGroup, Path, ParseResult>} and replaces {@code ScriptRunner::run}.
 *
 * <p>For one group it tries the {@code ACTIVE} versions in the order of {@link ScriptCatalogService}.
 * An attempt passes when the result is structurally {@code ok} and no validator of the group FAILs (the
 * rule the orchestrator applies afterwards, computed here with the same {@link Validators}). Every
 * attempt updates the version's counters. When no version passes and the per-group, per-job generation
 * budget is left, a new version is generated, statically checked and tried; a passing one becomes
 * {@code ACTIVE} at once, a failing one {@code FAILED}. The best available result is returned (or the
 * last {@link ScriptRunException} thrown) so the orchestrator's own branches, including the AI re-parse,
 * continue unchanged.</p>
 *
 * <p>The project, job and parse cache come from {@link ScriptCatalogContext}. Source text and cell
 * values are never logged.</p>
 */
@Slf4j
@Component
public class ScriptCatalogRunner {

    private static final int MAX_MESSAGES = 30;
    private static final int MAX_MESSAGE_CHARS = 300;
    private static final int MAX_TRACKED_BUDGETS = 10_000;

    private final ScriptRunner scriptRunner;
    private final ScriptCatalogService catalog;
    private final ScriptVersionDao versionDao;
    private final ScriptStaticCheck staticCheck;
    private final ScriptGenerator generator;
    private final Validators validators;
    private final Tolerances tolerances;
    private final int maxGenerations;

    /** Generations already used, per job and group. */
    private final Map<String, AtomicInteger> generationsUsed = new ConcurrentHashMap<>();

    public ScriptCatalogRunner(ScriptRunner scriptRunner, ScriptCatalogService catalog, ScriptVersionDao versionDao,
            ScriptStaticCheck staticCheck, ScriptGenerator generator, Validators validators,
            GdriveImportProperties props) {
        this.scriptRunner = scriptRunner;
        this.catalog = catalog;
        this.versionDao = versionDao;
        this.staticCheck = staticCheck;
        this.generator = generator;
        this.validators = validators;
        this.tolerances = Tolerances.from(props);
        this.maxGenerations = props.maxScriptGenerations();
    }

    /** One tried script: its raw result or failure, whether it passed, and why not. */
    private record Attempt(String source, Long versionId, ParseResult result, ScriptRunException error,
            boolean passed, List<String> messages) {
        boolean structuralOk() {
            return result != null && result.ok();
        }
    }

    /**
     * Returns the result of the first passing version; otherwise the best available failing result. Throws
     * the {@link ScriptRunException} of the last attempt when no attempt produced a result.
     */
    public ParseResult run(ParseGroup group, Path workbook) {
        ScriptCatalogContext.Scope scope = ScriptCatalogContext.current();
        Long projectId = scope == null ? null : scope.projectId();
        Long jobId = scope == null ? null : scope.jobId();
        ParseCache references = scope == null ? null : scope.parseCache();

        List<ScriptVersionEntity> order = catalog.attemptOrder(group, projectId);
        if (order.isEmpty()) {
            // no ACTIVE version (catalog not seeded): behave like the single shipped script of FOR-05-04b
            log.warn("Gdrive import: no active script version for {}, running the shipped script", group);
            return scriptRunner.run(group, workbook);
        }

        List<Attempt> catalogAttempts = new ArrayList<>();
        Attempt last = null;
        String lastSource = null;
        Long lastVersionId = null;
        for (ScriptVersionEntity version : order) {
            lastSource = version.getSource();
            if (version.getOrigin() == ScriptVersionOrigin.AI) {
                ScriptStaticCheck.CheckResult check = staticCheck.verify(version.getSource());
                if (!check.ok()) {
                    log.warn("Gdrive import: AI version {} of {} no longer passes the static check: {}",
                            version.getId(), group, check.reasonCode());
                    markStatus(version.getId(), ScriptVersionStatus.FAILED, "staticCheck", check.reasonCode());
                    continue; // not an attempt
                }
            }
            ScriptCatalogContext.throwIfCancelled(); // FOR-05-04d
            Attempt attempt = attempt(group, workbook, version.getSource(), version.getId(), references);
            record(version.getId(), attempt.passed());
            if (attempt.passed()) {
                publish(group, version.getId(), version.getVersionNo(), catalogAttempts.size() + 1, null, null,
                        null);
                return attempt.result();
            }
            catalogAttempts.add(attempt);
            last = attempt;
            lastVersionId = version.getId();
        }

        List<Attempt> generated = new ArrayList<>();
        if (!catalogAttempts.isEmpty()) {
            Attempt trial = generate(group, workbook, jobId, references, last, lastVersionId, generated);
            int tried = catalogAttempts.size() + generated.size();
            if (trial != null) {
                Integer no = versionNoOf(trial.versionId());
                publish(group, trial.versionId(), no, tried + 1, trial.versionId(), no, "ACTIVATED");
                return trial.result();
            }
            if (!generated.isEmpty()) {
                Long failedId = generated.get(generated.size() - 1).versionId();
                publish(group, null, null, tried, failedId, versionNoOf(failedId), "FAILED");
            } else {
                publish(group, null, null, tried, null, null, null);
            }
        }
        return best(catalogAttempts, generated);
    }

    /**
     * FOR-05-04d: the detection-only run used by status detection. Tries the {@code ACTIVE} versions in order and
     * returns the first passing result, or {@code null}. Never generates a script, never calls the AI, does not
     * use the generation budget and records nothing: no attempt counters, no {@code FAILED} marks, no version
     * usage for the report. Reference groups for the validators are read in detection mode too.
     */
    public ParseResult runDetection(ParseGroup group, Path workbook) {
        ScriptCatalogContext.Scope scope = ScriptCatalogContext.current();
        Long projectId = scope == null ? null : scope.projectId();
        ParseCache references = scope == null ? null : scope.parseCache();
        List<ScriptVersionEntity> order = catalog.attemptOrder(group, projectId);
        if (order.isEmpty()) {
            try {
                return scriptRunner.run(group, workbook);
            } catch (ScriptRunException e) {
                return null;
            }
        }
        for (ScriptVersionEntity version : order) {
            if (version.getOrigin() == ScriptVersionOrigin.AI && !staticCheck.verify(version.getSource()).ok()) {
                continue;
            }
            ParseResult result;
            try {
                result = scriptRunner.run(group, workbook, version.getSource());
            } catch (ScriptRunException e) {
                continue;
            }
            if (result == null || !result.ok()) {
                continue;
            }
            Map<ParseGroup, ParseResult> available = new EnumMap<>(ParseGroup.class);
            available.put(group, result);
            if (references != null) {
                for (ParseGroup ref : SheetParseOrchestrator.referencesOf(group)) {
                    try {
                        ParseResult reference = references.detect(ref).result();
                        if (reference != null) {
                            available.put(ref, reference);
                        }
                    } catch (RuntimeException e) {
                        log.debug("Gdrive import: reference group {} unavailable for {}", ref, group);
                    }
                }
            }
            List<ValidationResult> validation = validators.run(group, new ValidationContext(available, tolerances));
            if (validation.stream().noneMatch(ValidationResult::failed)) {
                return result;
            }
        }
        return null;
    }
    /** Reports the version usage of the group for the section report (design B7). */
    private void publish(ParseGroup group, Long versionId, Integer versionNo, int attemptsTried,
            Long generatedVersionId, Integer generatedVersionNo, String generationOutcome) {
        ScriptCatalogContext.recordUsage(group.code(), new ScriptCatalogContext.VersionUsage(versionId, versionNo,
                attemptsTried, generatedVersionId, generatedVersionNo, generationOutcome));
    }

    private Integer versionNoOf(Long versionId) {
        try {
            return versionId == null ? null : versionDao.findById(versionId).map(ScriptVersionEntity::getVersionNo)
                    .orElse(null);
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ generation

    /** Generates while the budget lasts; returns the passing trial attempt or {@code null}. */
    private Attempt generate(ParseGroup group, Path workbook, Long jobId, ParseCache references, Attempt failing,
            Long failingVersionId, List<Attempt> generatedAttempts) {
        Attempt current = failing;
        Long currentVersionId = failingVersionId;
        while (generator.isEnabled()) {
            ScriptCatalogContext.throwIfCancelled(); // FOR-05-04d: before an attempt, without using the budget
            if (!takeGeneration(jobId, group)) {
                break;
            }
            ScriptGenerationOutcome outcome;
            try {
                outcome = generator.generate(group, current.source(), current.messages(), workbook);
            } catch (RuntimeException e) {
                log.warn("Gdrive import: script generator for {} threw {}", group, e.toString());
                return null;
            }
            if (outcome == null || !outcome.ok()) {
                log.info("Gdrive import: script generation for {} failed: {}", group,
                        outcome == null ? "noOutcome" : outcome.failureCode());
                return null;
            }
            ScriptCatalogContext.throwIfCancelled(); // FOR-05-04d: the generation call is long; drop its result
            ScriptVersionEntity created = store(group, jobId, currentVersionId, current.messages(),
                    outcome.source());
            if (created == null) {
                return null;
            }
            ScriptStaticCheck.CheckResult check = staticCheck.verify(outcome.source());
            if (!check.ok()) {
                markStatus(created.getId(), ScriptVersionStatus.FAILED, "staticCheck", check.reasonCode());
                continue;
            }
            Attempt trial = attempt(group, workbook, outcome.source(), created.getId(), references);
            record(created.getId(), trial.passed());
            if (trial.passed()) {
                markStatus(created.getId(), ScriptVersionStatus.ACTIVE, null, null);
                log.info("Gdrive import: generated version {} of {} is active", created.getId(), group);
                return trial;
            }
            markStatus(created.getId(), ScriptVersionStatus.FAILED, "trial", firstMessage(trial.messages()));
            generatedAttempts.add(trial);
            current = trial;
            currentVersionId = created.getId();
        }
        return null;
    }

    /** Counts one generation of the group in the job; false when the budget is spent. */
    private boolean takeGeneration(Long jobId, ParseGroup group) {
        if (generationsUsed.size() > MAX_TRACKED_BUDGETS) {
            generationsUsed.clear();
        }
        AtomicInteger used = generationsUsed.computeIfAbsent(jobId + ":" + group.code(), k -> new AtomicInteger());
        return used.incrementAndGet() <= maxGenerations;
    }

    /** Stores the generated source as the next {@code INACTIVE} {@code AI} version (Requirement 3.3). */
    private ScriptVersionEntity store(ParseGroup group, Long jobId, Long failingVersionId, List<String> failures,
            String source) {
        try {
            Integer max = versionDao.findMaxVersionNo(group.code());
            ScriptVersionEntity v = new ScriptVersionEntity();
            v.setGroupCode(group.code());
            v.setVersionNo(max == null ? 1 : max + 1);
            v.setOrigin(ScriptVersionOrigin.AI);
            v.setStatus(ScriptVersionStatus.INACTIVE);
            v.setSource(source);
            v.setCreatedByJobId(jobId);
            Map<String, Object> context = new HashMap<>();
            context.put("group", group.code());
            context.put("jobId", jobId);
            context.put("failingVersionId", failingVersionId);
            context.put("failureCodes", truncate(failures));
            v.setPromptContext(context);
            return versionDao.save(v);
        } catch (RuntimeException e) {
            log.warn("Gdrive import: generated version of {} could not be stored: {}", group, e.toString());
            return null;
        }
    }

    // ------------------------------------------------------------------ attempts

    private Attempt attempt(ParseGroup group, Path workbook, String source, Long versionId, ParseCache references) {
        ParseResult result;
        try {
            result = scriptRunner.run(group, workbook, source);
        } catch (ScriptRunException e) {
            log.warn("Gdrive import: script of {} (version {}) failed: {}", group, versionId, e.code());
            return new Attempt(source, versionId, null, e, false, List.of("script:" + e.code()));
        }
        if (result == null || !result.ok()) {
            return new Attempt(source, versionId, result, null, false, structuralMessages(result));
        }
        List<ValidationResult> validation = validate(group, result, references);
        boolean noFailure = validation.stream().noneMatch(ValidationResult::failed);
        return new Attempt(source, versionId, result, null, noFailure,
                noFailure ? List.of() : validatorMessages(validation));
    }

    /** The validators of the group, run with the same inputs as {@code SheetParseOrchestrator.validate}. */
    private List<ValidationResult> validate(ParseGroup group, ParseResult result, ParseCache references) {
        Map<ParseGroup, ParseResult> available = new EnumMap<>(ParseGroup.class);
        available.put(group, result);
        if (references != null) {
            for (ParseGroup ref : SheetParseOrchestrator.referencesOf(group)) {
                try {
                    ParseResult reference = references.get(ref);
                    if (reference != null) {
                        available.put(ref, reference);
                    }
                } catch (JobCancelledException e) {
                    throw e;
                } catch (RuntimeException e) {
                    log.debug("Gdrive import: reference group {} unavailable for {}: {}", ref, group, e.toString());
                }
            }
        }
        return validators.run(group, new ValidationContext(available, tolerances));
    }

    private void record(Long versionId, boolean passed) {
        try {
            catalog.recordAttempt(versionId, passed);
        } catch (RuntimeException e) {
            log.warn("Gdrive import: attempt of version {} could not be recorded: {}", versionId, e.toString());
        }
    }

    /**
     * Sets the status of a version. Reloads the row first so the counters, which are updated by
     * statements, are not overwritten with stale values.
     */
    private void markStatus(Long versionId, ScriptVersionStatus status, String reasonKind, String reason) {
        try {
            versionDao.findById(versionId).ifPresent(v -> {
                v.setStatus(status);
                if (reasonKind != null) {
                    Map<String, Object> context = new HashMap<>();
                    if (v.getPromptContext() != null) {
                        context.putAll(v.getPromptContext());
                    }
                    context.put(reasonKind + "Failure", reason);
                    v.setPromptContext(context);
                }
                versionDao.save(v);
            });
        } catch (RuntimeException e) {
            log.warn("Gdrive import: version {} could not be marked {}: {}", versionId, status, e.toString());
        }
    }

    // ------------------------------------------------------------------ result selection

    /**
     * The best failing outcome for the orchestrator: the first structurally ok result in attempt order
     * (the preferred script's own output, validators failed), else the last result of any kind, else the
     * last exception.
     */
    private static ParseResult best(List<Attempt> catalogAttempts, List<Attempt> generatedAttempts) {
        List<Attempt> all = new ArrayList<>(catalogAttempts);
        all.addAll(generatedAttempts);
        for (Attempt a : all) {
            if (a.structuralOk()) {
                return a.result();
            }
        }
        ParseResult lastResult = null;
        ScriptRunException lastError = null;
        for (Attempt a : all) {
            if (a.result() != null) {
                lastResult = a.result();
            }
            if (a.error() != null) {
                lastError = a.error();
            }
        }
        if (lastResult != null) {
            return lastResult;
        }
        if (lastError != null) {
            throw lastError;
        }
        return null;
    }

    // ------------------------------------------------------------------ messages

    private static List<String> structuralMessages(ParseResult result) {
        List<String> out = new ArrayList<>();
        out.add("structure:notOk");
        if (result != null) {
            for (ParseModel.Diagnostic d : result.diagnostics()) {
                out.add("diagnostic:" + d.code()
                        + (d.sheet() == null ? "" : " sheet=" + d.sheet())
                        + (d.cell() == null ? "" : " cell=" + d.cell()));
            }
        }
        return out;
    }

    private static List<String> validatorMessages(List<ValidationResult> results) {
        List<String> out = new ArrayList<>();
        for (ValidationResult r : results) {
            if (!r.failed()) {
                continue;
            }
            out.add(r.code() + ":" + r.messageCode());
            int n = 0;
            for (ValidationResult.Mismatch m : r.mismatches()) {
                if (n++ == 20) {
                    break;
                }
                out.add(r.code() + ": " + m.subject() + " expected=" + m.expected() + " actual=" + m.actual()
                        + (m.row() == null ? "" : " row=" + m.row()));
            }
        }
        return out;
    }

    private static List<String> truncate(List<String> messages) {
        List<String> out = new ArrayList<>();
        for (String m : messages) {
            if (out.size() == MAX_MESSAGES) {
                break;
            }
            out.add(m.length() > MAX_MESSAGE_CHARS ? m.substring(0, MAX_MESSAGE_CHARS) : m);
        }
        return out;
    }

    private static String firstMessage(List<String> messages) {
        return messages.isEmpty() ? "unknown" : truncate(messages.subList(0, 1)).get(0);
    }
}
