package com.foremen.service.gdriveimport.parse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.foremen.service.gdriveimport.ai.AiReparseClient;
import com.foremen.service.gdriveimport.ai.AiReparseOutcome;
import com.foremen.service.gdriveimport.ai.DisabledAiReparseClient;
import com.foremen.service.gdriveimport.script.ScriptRunException;
import com.foremen.service.gdriveimport.section.ParseCache;
import com.foremen.service.gdriveimport.validate.Tolerances;
import com.foremen.service.gdriveimport.validate.ValidationContext;
import com.foremen.service.gdriveimport.validate.ValidationResult;
import com.foremen.service.gdriveimport.validate.ValidationStatus;
import com.foremen.service.gdriveimport.validate.Validator;
import com.foremen.service.gdriveimport.validate.Validators;

/** FOR-05-04b task 3.7 - script, validators, one AI re-parse, accept or fail (Requirements 4.3-4.5, 7.3). */
class SheetParseOrchestratorTest {

    private static final Path WB = Path.of("wb.xlsx");
    private static final String FIXED = "fixed";

    /** Fails unless the result of the group carries the diagnostic {@code fixed}. */
    private record FakeValidator(ParseGroup group) implements Validator {
        @Override
        public String code() {
            return "fake" + group;
        }

        @Override
        public ParseGroup ownerGroup() {
            return group;
        }

        @Override
        public ParseGroup reparseGroup() {
            return group;
        }

        @Override
        public ValidationResult validate(ValidationContext ctx) {
            ParseResult r = ctx.results().get(group);
            boolean fixed = r.diagnostics().stream().anyMatch(d -> FIXED.equals(d.code()));
            return fixed ? ValidationResult.pass(code())
                    : ValidationResult.of(code(), ValidationStatus.FAIL, List.of(new ValidationResult.Mismatch(
                            "total", BigDecimal.TEN, BigDecimal.ONE, 3)));
        }
    }

    private static ParseResult ok(ParseGroup g, boolean fixed) {
        return new ParseResult(g, 1, true, null,
                fixed ? List.of(new ParseModel.Diagnostic(FIXED, null, null, null)) : List.of());
    }

    private static ParseResult notOk(ParseGroup g) {
        return new ParseResult(g, 1, false, null, List.of(new ParseModel.Diagnostic("anchorMissing", "Oferta", "A1", null)));
    }

    /** AI that records its calls and answers with the given outcome. */
    private static final class RecordingAi implements AiReparseClient {
        final List<List<String>> messages = new ArrayList<>();
        final AiReparseOutcome answer;

        RecordingAi(AiReparseOutcome answer) {
            this.answer = answer;
        }

        @Override
        public boolean isEnabled() {
            return true;
        }

        @Override
        public AiReparseOutcome reparse(ParseGroup group, Path workbook, ParseResult previous, List<String> m) {
            messages.add(m);
            return answer;
        }
    }

    private static SheetParseOrchestrator orchestrator(ParseResult scriptResult, AiReparseClient ai) {
        List<Validator> fakes = new ArrayList<>();
        for (ParseGroup g : ParseGroup.values()) {
            fakes.add(new FakeValidator(g));
        }
        return new SheetParseOrchestrator((g, wb) -> scriptResult == null ? null : withGroup(scriptResult, g),
                new Validators(fakes), ai, Tolerances.defaults());
    }

    private static ParseResult withGroup(ParseResult r, ParseGroup g) {
        return new ParseResult(g, r.version(), r.ok(), r.data(), r.diagnostics());
    }

    private static ParseOutcome parse(SheetParseOrchestrator o, ParseGroup g) {
        return o.parse(g, WB, new ParseCache(x -> null));
    }

    /** FOR-05-04d: a failing detection script never reaches the AI and the full script step. */
    @Test
    void detectionFailureNeverCallsAiNorTheFullScriptStep() {
        RecordingAi ai = new RecordingAi(AiReparseOutcome.success(ok(ParseGroup.OFERTA, true)));
        int[] fullCalls = {0};
        SheetParseOrchestrator o = new SheetParseOrchestrator((g, wb) -> {
            fullCalls[0]++;
            return ok(g, true);
        }, (g, wb) -> null, new Validators(List.of()), ai, Tolerances.defaults());
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> o.detect(ParseGroup.OFERTA, WB, new ParseCache(x -> null)))
                .isInstanceOf(GroupParseFailedException.class);
        assertThat(ai.messages).isEmpty();
        assertThat(fullCalls[0]).isZero();
    }
    @Test
    void detectionAcceptsAPassingDetectionScript() {
        SheetParseOrchestrator o = new SheetParseOrchestrator((g, wb) -> null, (g, wb) -> ok(g, true),
                new Validators(List.of()), new RecordingAi(AiReparseOutcome.failed(AiReparseOutcome.DISABLED)),
                Tolerances.defaults());
        assertThat(o.detect(ParseGroup.OFERTA, WB, new ParseCache(x -> null)).parseMethod())
                .isEqualTo(ParseOutcome.SCRIPT);
    }
    @Test
    void scriptResultThatPassesIsAcceptedWithoutAi() {
        RecordingAi ai = new RecordingAi(AiReparseOutcome.failed(AiReparseOutcome.CALL_FAILED));
        ParseOutcome out = parse(orchestrator(ok(ParseGroup.OFERTA, true), ai), ParseGroup.OFERTA);

        assertThat(out.parseMethod()).isEqualTo(ParseOutcome.SCRIPT);
        assertThat(out.acceptedWithWarning()).isFalse();
        assertThat(out.fallbackMessages()).isEmpty();
        assertThat(out.validators()).extracting(ValidationResult::status).containsOnly(ValidationStatus.PASS);
        assertThat(ai.messages).isEmpty();
    }

    @Test
    void validatorFailureTriggersOneAiReparseThatFixesIt() {
        RecordingAi ai = new RecordingAi(AiReparseOutcome.success(ok(ParseGroup.OFERTA, true)));
        ParseOutcome out = parse(orchestrator(ok(ParseGroup.OFERTA, false), ai), ParseGroup.OFERTA);

        assertThat(out.parseMethod()).isEqualTo(ParseOutcome.AI);
        assertThat(out.acceptedWithWarning()).isFalse();
        assertThat(out.validators()).extracting(ValidationResult::status).containsOnly(ValidationStatus.PASS);
        assertThat(out.fallbackMessages()).anyMatch(m -> m.contains("fakeOFERTA:mismatch"))
                .anyMatch(m -> m.contains("expected=10") && m.contains("row=3"));
        assertThat(ai.messages).hasSize(1);
        assertThat(ai.messages.get(0)).isEqualTo(out.fallbackMessages());
    }

    @Test
    void scriptCrashGoesToAiAndAnAcceptedAnswerWins() {
        RecordingAi ai = new RecordingAi(AiReparseOutcome.success(ok(ParseGroup.WYMIARY, true)));
        SheetParseOrchestrator o = new SheetParseOrchestrator((g, wb) -> {
            throw new ScriptRunException(ScriptRunException.Code.CRASH, "boom");
        }, new Validators(List.of(new FakeValidator(ParseGroup.WYMIARY))), ai, Tolerances.defaults());

        ParseOutcome out = parse(o, ParseGroup.WYMIARY);

        assertThat(out.parseMethod()).isEqualTo(ParseOutcome.AI);
        assertThat(out.fallbackMessages()).containsExactly("script:CRASH");
    }

    @Test
    void essentialGroupFailsWhenAiAnswerAlsoFailsValidators() {
        RecordingAi ai = new RecordingAi(AiReparseOutcome.success(ok(ParseGroup.OFERTA, false)));
        SheetParseOrchestrator o = orchestrator(ok(ParseGroup.OFERTA, false), ai);

        assertThatThrownBy(() -> parse(o, ParseGroup.OFERTA))
                .isInstanceOfSatisfying(GroupParseFailedException.class, e -> {
                    assertThat(e.group()).isEqualTo(ParseGroup.OFERTA);
                    assertThat(e.failureCode()).isEqualTo(GroupParseFailedException.FAILURE_CODE);
                    assertThat(e.aiFailureCode()).isEqualTo("validatorsFailed");
                    assertThat(e.validators()).extracting(ValidationResult::status).containsOnly(ValidationStatus.FAIL);
                });
        assertThat(ai.messages).hasSize(1);
    }

    @Test
    void essentialGroupFailsWhenAiAnswerIsRejected() {
        RecordingAi ai = new RecordingAi(AiReparseOutcome.failed(AiReparseOutcome.INVALID_JSON));

        assertThatThrownBy(() -> parse(orchestrator(ok(ParseGroup.WYMIARY, false), ai), ParseGroup.WYMIARY))
                .isInstanceOfSatisfying(GroupParseFailedException.class,
                        e -> assertThat(e.aiFailureCode()).isEqualTo(AiReparseOutcome.INVALID_JSON));
    }

    @Test
    void nonEssentialGroupIsAcceptedWithTheFailedValidatorAndAWarning() {
        RecordingAi ai = new RecordingAi(AiReparseOutcome.success(ok(ParseGroup.WORKERS, false)));
        ParseOutcome out = parse(orchestrator(ok(ParseGroup.WORKERS, false), ai), ParseGroup.WORKERS);

        assertThat(out.acceptedWithWarning()).isTrue();
        assertThat(out.parseMethod()).isEqualTo(ParseOutcome.SCRIPT);
        assertThat(out.result().ok()).isTrue();
        assertThat(out.validators()).extracting(ValidationResult::status).containsOnly(ValidationStatus.FAIL);
        assertThat(out.aiFailureCode()).isEqualTo("validatorsFailed");
        assertThat(ai.messages).hasSize(1);
    }

    @Test
    void nonEssentialGroupWithoutAnyUsableResultFails() {
        RecordingAi ai = new RecordingAi(AiReparseOutcome.failed(AiReparseOutcome.NOT_OK));

        assertThatThrownBy(() -> parse(orchestrator(notOk(ParseGroup.DOSTAW), ai), ParseGroup.DOSTAW))
                .isInstanceOfSatisfying(GroupParseFailedException.class, e -> {
                    assertThat(e.group()).isEqualTo(ParseGroup.DOSTAW);
                    assertThat(e.fallbackMessages()).contains("structure:notOk")
                            .anyMatch(m -> m.startsWith("diagnostic:anchorMissing"));
                });
    }

    @Test
    void aiDisabledEssentialFailsAndNonEssentialIsAcceptedWithWarning() {
        SheetParseOrchestrator essential = orchestrator(ok(ParseGroup.OFERTA, false), new DisabledAiReparseClient());
        assertThatThrownBy(() -> parse(essential, ParseGroup.OFERTA))
                .isInstanceOfSatisfying(GroupParseFailedException.class,
                        e -> assertThat(e.aiFailureCode()).isEqualTo(AiReparseOutcome.DISABLED));

        SheetParseOrchestrator other = orchestrator(ok(ParseGroup.MATERIALS, false), new DisabledAiReparseClient());
        ParseOutcome out = parse(other, ParseGroup.MATERIALS);
        assertThat(out.acceptedWithWarning()).isTrue();
        assertThat(out.aiFailureCode()).isEqualTo(AiReparseOutcome.DISABLED);
    }

    @Test
    void aiDisabledAndScriptNotOkFailsEvenForANonEssentialGroup() {
        SheetParseOrchestrator o = orchestrator(notOk(ParseGroup.ROZLICZENIE), new DisabledAiReparseClient());

        assertThatThrownBy(() -> parse(o, ParseGroup.ROZLICZENIE)).isInstanceOf(GroupParseFailedException.class);
    }

    @Test
    void cacheRunsTheScriptAndTheAiOncePerGroupAndCachesTheFailure() {
        AtomicInteger scriptRuns = new AtomicInteger();
        RecordingAi ai = new RecordingAi(AiReparseOutcome.failed(AiReparseOutcome.CALL_FAILED));
        SheetParseOrchestrator o = new SheetParseOrchestrator((g, wb) -> {
            scriptRuns.incrementAndGet();
            return ok(g, g == ParseGroup.SUMA);
        }, new Validators(List.of(new FakeValidator(ParseGroup.SUMA), new FakeValidator(ParseGroup.OFERTA))), ai,
                Tolerances.defaults());
        ParseCache cache = o.newCache(WB);

        assertThat(cache.outcome(ParseGroup.SUMA).parseMethod()).isEqualTo(ParseOutcome.SCRIPT);
        assertThat(cache.get(ParseGroup.SUMA)).isSameAs(cache.outcome(ParseGroup.SUMA).result());
        assertThatThrownBy(() -> cache.get(ParseGroup.OFERTA)).isInstanceOf(GroupParseFailedException.class);
        assertThatThrownBy(() -> cache.outcome(ParseGroup.OFERTA)).isInstanceOf(GroupParseFailedException.class);

        // SUMA, OFERTA and its reference group DODATKOWE (SUMA comes from the cache)
        assertThat(scriptRuns.get()).isEqualTo(3);
        assertThat(ai.messages).hasSize(1);
    }
}
