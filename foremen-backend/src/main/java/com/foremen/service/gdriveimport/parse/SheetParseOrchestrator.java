package com.foremen.service.gdriveimport.parse;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.service.gdriveimport.ai.AiReparseClient;
import com.foremen.service.gdriveimport.ai.AiReparseOutcome;
import com.foremen.service.gdriveimport.script.ScriptRunException;
import com.foremen.service.gdriveimport.script.catalog.ScriptCatalogContext;
import com.foremen.service.gdriveimport.script.catalog.ScriptCatalogRunner;
import com.foremen.service.gdriveimport.section.JobCancelledException;
import com.foremen.service.gdriveimport.section.ParseCache;
import com.foremen.service.gdriveimport.validate.OfertaVsSumaCategories;
import com.foremen.service.gdriveimport.validate.OfertaVsSumaTotal;
import com.foremen.service.gdriveimport.validate.Tolerances;
import com.foremen.service.gdriveimport.validate.WymiaryFloorSum;
import com.foremen.service.gdriveimport.validate.ValidationContext;
import com.foremen.service.gdriveimport.validate.ValidationResult;
import com.foremen.service.gdriveimport.validate.Validators;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;

/**
 * FOR-05-04b (design B4, B5; Requirements 4.3 to 4.5, 7.3) - parses one sheet group:
 * script, structural check, validators; when that is not accepted, one AI re-parse and the same
 * validators again.
 *
 * <ul>
 *   <li>accepted at once: {@code parseMethod=SCRIPT};</li>
 *   <li>accepted after the AI re-parse: {@code parseMethod=AI}; the messages that triggered it are kept;</li>
 *   <li>still failing: {@code WYMIARY} and {@code OFERTA} fail ({@link GroupParseFailedException}, the
 *       job cannot continue); any other group is accepted with the FAILed validator and a warning, as
 *       long as some result with {@code ok=true} exists. Without a usable result the group fails too;</li>
 *   <li>AI disabled or failed: treated like a failed re-parse.</li>
 * </ul>
 *
 * Validators that compare with other groups get them from the job's {@link ParseCache} (one script run
 * per group per job); a group that cannot be obtained is simply missing, and the validator reports
 * {@code inputMissing}. One cache per job is created with {@link #newCache(Path)}.
 */
@Slf4j
@Component
public class SheetParseOrchestrator {

    /** Groups whose failure stops the job (design B4). */
    public static final Set<ParseGroup> ESSENTIAL = Set.copyOf(EnumSet.of(ParseGroup.WYMIARY, ParseGroup.OFERTA));

    /** Reference groups the validators of a group read besides the group itself. */
    private static final Map<ParseGroup, List<ParseGroup>> REFERENCES = referenceMap();

    private static final int MAX_MISMATCHES_IN_MESSAGE = 20;
    private static final String ESTIMATE_TOTAL = "ESTIMATE_TOTAL";
    private static final String FLOOR_AREA = "FLOOR_AREA";

    private final BiFunction<ParseGroup, Path, ParseResult> script;
    private final BiFunction<ParseGroup, Path, ParseResult> detectionScript;
    private final Validators validators;
    private final AiReparseClient ai;
    private final Tolerances tolerances;

    @Autowired
    public SheetParseOrchestrator(ScriptCatalogRunner scriptRunner, Validators validators, AiReparseClient ai,
                                  GdriveImportProperties props) {
        this(scriptRunner::run, scriptRunner::runDetection, validators, ai, Tolerances.from(props));
    }

    /** The reference groups the validators of {@code group} read besides the group itself. */
    public static List<ParseGroup> referencesOf(ParseGroup group) {
        return REFERENCES.getOrDefault(group, List.of());
    }

    /** Test seam: the script step is a function. */
    public SheetParseOrchestrator(BiFunction<ParseGroup, Path, ParseResult> script, Validators validators,
                                  AiReparseClient ai, Tolerances tolerances) {
        this(script, script, validators, ai, tolerances);
    }
    /** FOR-05-04d: also takes the detection-only script step (active scripts only, no generation). */
    public SheetParseOrchestrator(BiFunction<ParseGroup, Path, ParseResult> script,
                                  BiFunction<ParseGroup, Path, ParseResult> detectionScript, Validators validators,
                                  AiReparseClient ai, Tolerances tolerances) {
        this.script = script;
        this.detectionScript = detectionScript;
        this.validators = validators;
        this.ai = ai;
        this.tolerances = tolerances;
    }

    /** The cache of one job: each group is parsed (and re-parsed) at most once. */
    public ParseCache newCache(Path workbook) {
        ParseCache[] holder = new ParseCache[1];
        holder[0] = ParseCache.ofOutcomes(group -> parse(group, workbook, holder[0]),
                group -> detect(group, workbook, holder[0]));
        return holder[0];
    }

    /**
     * Parses one group. Reference groups are read from {@code references}.
     *
     * @throws GroupParseFailedException when the group is not accepted
     */
    public ParseOutcome parse(ParseGroup group, Path workbook, ParseCache references) {
        ParseResult scriptResult = null;
        String scriptFailure = null;
        try {
            scriptResult = script.apply(group, workbook);
        } catch (ScriptRunException e) {
            scriptFailure = "script:" + e.code();
            log.warn("Gdrive import: script of {} failed: {}", group, e.code());
        }
        boolean structuralOk = scriptResult != null && scriptResult.ok();
        List<ValidationResult> scriptValidators = List.of();
        if (structuralOk) {
            scriptValidators = validate(group, scriptResult, references);
            if (noFailure(scriptValidators)) {
                return new ParseOutcome(scriptResult, ParseOutcome.SCRIPT, scriptValidators, List.of(), false, null);
            }
        }

        List<String> messages = structuralOk
                ? validatorMessages(scriptValidators)
                : structuralMessages(scriptResult, scriptFailure);

        // The AI is asked only when it can help: a structural failure, or a validator that names this group.
        boolean aiCanHelp = !structuralOk || validators.reparseGroups(scriptValidators).contains(group);
        AiReparseOutcome aiOutcome = aiCanHelp
                ? reparse(group, workbook, scriptResult, messages)
                : null;
        String aiFailure = aiOutcome == null ? "noReparseTarget" : aiOutcome.failureCode();

        ParseResult aiResult = null;
        List<ValidationResult> aiValidators = List.of();
        if (aiOutcome != null && aiOutcome.ok() && aiOutcome.result().ok()) {
            aiResult = aiOutcome.result();
            aiValidators = validate(group, aiResult, references);
            if (noFailure(aiValidators)) {
                return new ParseOutcome(aiResult, ParseOutcome.AI, aiValidators, messages, false, null);
            }
            aiFailure = "validatorsFailed";
        } else if (aiOutcome != null && aiOutcome.ok()) {
            aiFailure = AiReparseOutcome.NOT_OK;
        }

        // Not accepted by either route (Requirements 4.5, 7.3).
        if (!ESSENTIAL.contains(group)) {
            if (structuralOk) {
                return new ParseOutcome(scriptResult, ParseOutcome.SCRIPT, scriptValidators, messages, true, aiFailure);
            }
            if (aiResult != null) {
                return new ParseOutcome(aiResult, ParseOutcome.AI, aiValidators, messages, true, aiFailure);
            }
        }
        List<ValidationResult> reported = aiResult != null ? aiValidators : scriptValidators;

        // FOR-05-04c (Requirements 23.5, 23.6, 24.1, 24.12): the AI re-parse has been tried; the outcomes that
        // are a question for the user, or a category split with a tying total, no longer fail the group.
        ParseResult best = aiResult != null ? aiResult : (structuralOk ? scriptResult : null);
        if (best != null) {
            String method = aiResult != null ? ParseOutcome.AI : ParseOutcome.SCRIPT;
            Set<String> failing = failingCodes(reported);
            if (group == ParseGroup.OFERTA) {
                if (failing.equals(Set.of(OfertaVsSumaCategories.CODE))) {
                    List<ValidationResult> accepted = reported.stream()
                            .map(r -> r.failed() ? r.asCategoryOnly() : r).toList();
                    return new ParseOutcome(best, method, accepted, messages, true, aiFailure);
                }
                if (failing.contains(OfertaVsSumaTotal.CODE)
                        && Set.of(OfertaVsSumaTotal.CODE, OfertaVsSumaCategories.CODE).containsAll(failing)) {
                    return new ParseOutcome(best, method, reported, messages, true, aiFailure,
                            Optional.of(new DecisionRequest(ESTIMATE_TOTAL, ParseGroup.OFERTA.name(),
                                    details(reported, OfertaVsSumaTotal.CODE, OfertaVsSumaCategories.CODE))));
                }
            }
            if (group == ParseGroup.WYMIARY && failing.equals(Set.of(WymiaryFloorSum.CODE))) {
                return new ParseOutcome(best, method, reported, messages, true, aiFailure,
                        Optional.of(new DecisionRequest(FLOOR_AREA, ParseGroup.WYMIARY.name(),
                                details(reported, WymiaryFloorSum.CODE, null))));
            }
        }
        throw new GroupParseFailedException(group, aiResult != null ? ParseOutcome.AI : ParseOutcome.SCRIPT,
                reported, messages, aiFailure);
    }

    /**
     * FOR-05-04d: parses one group for status detection only. Uses the detection script step (active catalogue
     * scripts, no generation) and the validators; never calls the AI. Reference groups are read in detection
     * mode too.
     *
     * @throws GroupParseFailedException when the script does not read the group or a validator fails
     */
    public ParseOutcome detect(ParseGroup group, Path workbook, ParseCache references) {
        ParseResult result = null;
        String failure = "detection:notOk";
        try {
            result = detectionScript.apply(group, workbook);
        } catch (ScriptRunException e) {
            failure = "script:" + e.code();
            log.debug("Gdrive import: detection script of {} failed: {}", group, e.code());
        }
        if (result != null && result.ok()) {
            List<ValidationResult> results = validate(group, result, references, true);
            if (noFailure(results)) {
                return new ParseOutcome(result, ParseOutcome.SCRIPT, results, List.of(), false, null);
            }
            failure = "detection:validatorsFailed";
        }
        throw new GroupParseFailedException(group, ParseOutcome.SCRIPT, List.of(), List.of(failure), "detectionOnly");
    }
    private static Set<String> failingCodes(List<ValidationResult> results) {
        Set<String> out = new LinkedHashSet<>();
        for (ValidationResult r : results) {
            if (r.failed()) {
                out.add(r.code());
            }
        }
        return out;
    }

    /**
     * Figures shown with a decision. {@code primary} supplies {@code declared} (expected), {@code actual},
     * {@code difference} and {@code row}; {@code categories} (optional) supplies {@code categoryDifferences}.
     */
    private static Map<String, Object> details(List<ValidationResult> results, String primary, String categories) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (ValidationResult r : results) {
            if (r.code().equals(primary) && !r.mismatches().isEmpty()) {
                ValidationResult.Mismatch m = r.mismatches().get(0);
                out.put("declared", m.expected());
                out.put("actual", m.actual());
                out.put("difference", m.difference());
                if (m.row() != null) {
                    out.put("row", m.row());
                }
            } else if (categories != null && r.code().equals(categories) && r.failed()) {
                List<Map<String, Object>> diffs = new ArrayList<>();
                for (ValidationResult.Mismatch m : r.mismatches()) {
                    Map<String, Object> d = new LinkedHashMap<>();
                    d.put("subject", m.subject());
                    d.put("expected", m.expected());
                    d.put("actual", m.actual());
                    d.put("difference", m.difference());
                    if (m.row() != null) {
                        d.put("row", m.row());
                    }
                    diffs.add(d);
                }
                out.put("categoryDifferences", diffs);
            }
        }
        return out;
    }

    private AiReparseOutcome reparse(ParseGroup group, Path workbook, ParseResult previous, List<String> messages) {
        ScriptCatalogContext.throwIfCancelled(); // FOR-05-04d: no AI re-parse for a cancelled job
        if (!ai.isEnabled()) {
            return AiReparseOutcome.failed(AiReparseOutcome.DISABLED);
        }
        try {
            return ai.reparse(group, workbook, previous, messages);
        } catch (JobCancelledException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("Gdrive import: AI re-parse of {} threw {}", group, e.toString());
            return AiReparseOutcome.failed(AiReparseOutcome.CALL_FAILED);
        }
    }

    private List<ValidationResult> validate(ParseGroup group, ParseResult result, ParseCache references) {
        return validate(group, result, references, false);
    }
    private List<ValidationResult> validate(ParseGroup group, ParseResult result, ParseCache references,
                                            boolean detection) {
        Map<ParseGroup, ParseResult> available = new EnumMap<>(ParseGroup.class);
        available.put(group, result);
        for (ParseGroup ref : REFERENCES.getOrDefault(group, List.of())) {
            try {
                ParseResult reference = detection ? references.detect(ref).result() : references.get(ref);
                if (reference != null) {
                    available.put(ref, reference);
                }
            } catch (JobCancelledException e) {
                throw e;
            } catch (RuntimeException e) {
                // a failed reference group is missing for the validator (inputMissing)
                log.debug("Gdrive import: reference group {} unavailable for {}: {}", ref, group, e.toString());
            }
        }
        return validators.run(group, new ValidationContext(available, tolerances));
    }

    private static boolean noFailure(List<ValidationResult> results) {
        return results.stream().noneMatch(ValidationResult::failed);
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
                if (n++ == MAX_MISMATCHES_IN_MESSAGE) {
                    break;
                }
                out.add(r.code() + ": " + m.subject() + " expected=" + m.expected() + " actual=" + m.actual()
                        + (m.row() == null ? "" : " row=" + m.row()));
            }
        }
        return out;
    }

    private static List<String> structuralMessages(ParseResult result, String scriptFailure) {
        List<String> out = new ArrayList<>();
        if (scriptFailure != null) {
            out.add(scriptFailure);
        }
        if (result != null) {
            out.add("structure:notOk");
            for (ParseModel.Diagnostic d : result.diagnostics()) {
                out.add("diagnostic:" + d.code()
                        + (d.sheet() == null ? "" : " sheet=" + d.sheet())
                        + (d.cell() == null ? "" : " cell=" + d.cell()));
            }
        }
        return out;
    }

    private static Map<ParseGroup, List<ParseGroup>> referenceMap() {
        Map<ParseGroup, List<ParseGroup>> m = new EnumMap<>(ParseGroup.class);
        m.put(ParseGroup.OFERTA, List.of(ParseGroup.SUMA, ParseGroup.DODATKOWE));
        m.put(ParseGroup.HARMONOGRAM_PRAC, List.of(ParseGroup.SUMA));
        m.put(ParseGroup.WORKERS, List.of(ParseGroup.OFERTA));
        return m;
    }
}
