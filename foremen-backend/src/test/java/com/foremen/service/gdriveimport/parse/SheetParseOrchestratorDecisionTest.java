package com.foremen.service.gdriveimport.parse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.foremen.service.gdriveimport.ai.AiReparseClient;
import com.foremen.service.gdriveimport.ai.AiReparseOutcome;
import com.foremen.service.gdriveimport.section.ParseCache;
import com.foremen.service.gdriveimport.validate.OfertaVsSumaCategories;
import com.foremen.service.gdriveimport.validate.OfertaVsSumaTotal;
import com.foremen.service.gdriveimport.validate.Tolerances;
import com.foremen.service.gdriveimport.validate.ValidationContext;
import com.foremen.service.gdriveimport.validate.ValidationResult;
import com.foremen.service.gdriveimport.validate.ValidationStatus;
import com.foremen.service.gdriveimport.validate.Validator;
import com.foremen.service.gdriveimport.validate.Validators;
import com.foremen.service.gdriveimport.validate.WymiaryFloorSum;

/**
 * FOR-05-04c task 20.4 - decision and category-only branches of {@link SheetParseOrchestrator}
 * (Requirements 23.5, 23.6, 24.1, 24.12).
 */
class SheetParseOrchestratorDecisionTest {

    private static final Path WB = Path.of("wb.xlsx");
    private static final String FIXED = "fixed";

    /** A validator of the given code and group whose result is chosen from the parse result. */
    private record Stub(String code, ParseGroup group, Function<ParseResult, ValidationResult> fn)
            implements Validator {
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
            return fn.apply(ctx.results().get(group));
        }
    }

    private static ValidationResult failing(String code, String subject) {
        return ValidationResult.of(code, ValidationStatus.FAIL, List.of(new ValidationResult.Mismatch(
                subject, BigDecimal.valueOf(100), BigDecimal.valueOf(90), 7)));
    }

    /** Always fails with the given result. */
    private static Validator always(String code, ParseGroup g, boolean fail) {
        return new Stub(code, g, r -> fail ? failing(code, "x") : ValidationResult.pass(code));
    }

    private static ParseResult result(ParseGroup g, boolean ok) {
        return new ParseResult(g, 1, ok, null, List.of());
    }

    private static final class Ai implements AiReparseClient {
        final AtomicInteger calls = new AtomicInteger();
        final AiReparseOutcome answer;

        Ai(AiReparseOutcome answer) {
            this.answer = answer;
        }

        @Override
        public boolean isEnabled() {
            return true;
        }

        @Override
        public AiReparseOutcome reparse(ParseGroup group, Path workbook, ParseResult previous, List<String> m) {
            calls.incrementAndGet();
            return answer;
        }
    }

    private static SheetParseOrchestrator orchestrator(AtomicInteger scriptRuns, Ai ai, Validator... vs) {
        return new SheetParseOrchestrator((g, wb) -> {
            scriptRuns.incrementAndGet();
            return result(g, true);
        }, new Validators(new ArrayList<>(List.of(vs))), ai, Tolerances.defaults());
    }

    /** FOR-05-04d: a failing group of a cancelled job is not re-parsed by the AI. */
    @Test
    void cancelSkipsTheAiReparse() {
        Ai ai = aiStillWrong(ParseGroup.OFERTA);
        SheetParseOrchestrator o = orchestrator(new AtomicInteger(), ai,
                always(OfertaVsSumaTotal.CODE, ParseGroup.OFERTA, true));
        try (var ignored = com.foremen.service.gdriveimport.script.catalog.ScriptCatalogContext
                .open(1L, 1L, null, () -> true)) {
            assertThatThrownBy(() -> parse(o, ParseGroup.OFERTA))
                    .isInstanceOf(com.foremen.service.gdriveimport.section.JobCancelledException.class);
        }
        assertThat(ai.calls.get()).isZero();
    }

    private static ParseOutcome parse(SheetParseOrchestrator o, ParseGroup g) {
        return o.parse(g, WB, new ParseCache(x -> null));
    }

    private static Ai aiStillWrong(ParseGroup g) {
        return new Ai(AiReparseOutcome.success(result(g, true)));
    }

    @Test
    void totalFailingAfterReparseGivesEstimateTotalDecision() {
        Ai ai = aiStillWrong(ParseGroup.OFERTA);
        SheetParseOrchestrator o = orchestrator(new AtomicInteger(), ai,
                always(OfertaVsSumaTotal.CODE, ParseGroup.OFERTA, true),
                always(OfertaVsSumaCategories.CODE, ParseGroup.OFERTA, false));

        ParseOutcome out = parse(o, ParseGroup.OFERTA);

        assertThat(ai.calls.get()).isEqualTo(1);
        assertThat(out.decision()).isPresent();
        DecisionRequest d = out.decision().get();
        assertThat(d.code()).isEqualTo("ESTIMATE_TOTAL");
        assertThat(d.group()).isEqualTo("OFERTA");
        assertThat(d.details()).containsEntry("declared", BigDecimal.valueOf(100))
                .containsEntry("actual", BigDecimal.valueOf(90)).containsEntry("row", 7);
        assertThat(out.acceptedWithWarning()).isTrue();
        assertThat(out.parseMethod()).isEqualTo(ParseOutcome.AI);
    }

    @Test
    void totalAndCategoriesBothFailingGiveDecisionWithCategoryDifferences() {
        SheetParseOrchestrator o = orchestrator(new AtomicInteger(), aiStillWrong(ParseGroup.OFERTA),
                always(OfertaVsSumaTotal.CODE, ParseGroup.OFERTA, true),
                always(OfertaVsSumaCategories.CODE, ParseGroup.OFERTA, true));

        DecisionRequest d = parse(o, ParseGroup.OFERTA).decision().orElseThrow();

        assertThat(d.code()).isEqualTo("ESTIMATE_TOTAL");
        assertThat(d.details()).containsKey("categoryDifferences");
    }

    @Test
    void categoriesAloneFailingWithTotalTyingIsAcceptedWithCategoryOnlyWarning() {
        SheetParseOrchestrator o = orchestrator(new AtomicInteger(), aiStillWrong(ParseGroup.OFERTA),
                always(OfertaVsSumaTotal.CODE, ParseGroup.OFERTA, false),
                always(OfertaVsSumaCategories.CODE, ParseGroup.OFERTA, true));

        ParseOutcome out = parse(o, ParseGroup.OFERTA);

        assertThat(out.decision()).isEmpty();
        assertThat(out.acceptedWithWarning()).isTrue();
        assertThat(out.validators()).noneMatch(ValidationResult::failed);
        assertThat(out.validators()).filteredOn(r -> r.code().equals(OfertaVsSumaCategories.CODE))
                .singleElement().satisfies(r -> {
                    assertThat(r.categoryOnly()).isTrue();
                    assertThat(r.status()).isEqualTo(ValidationStatus.WARN);
                    assertThat(r.mismatches()).hasSize(1);
                });
    }

    @Test
    void ofertaStructuralFailureStillThrows() {
        Ai ai = new Ai(AiReparseOutcome.failed(AiReparseOutcome.NOT_OK));
        SheetParseOrchestrator o = new SheetParseOrchestrator((g, wb) -> result(g, false),
                new Validators(List.of(always(OfertaVsSumaTotal.CODE, ParseGroup.OFERTA, true))), ai,
                Tolerances.defaults());

        assertThatThrownBy(() -> parse(o, ParseGroup.OFERTA)).isInstanceOf(GroupParseFailedException.class);
    }

    @Test
    void ofertaWithAnotherFailingValidatorStillThrows() {
        SheetParseOrchestrator o = orchestrator(new AtomicInteger(), aiStillWrong(ParseGroup.OFERTA),
                always(OfertaVsSumaTotal.CODE, ParseGroup.OFERTA, true),
                always("somethingElse", ParseGroup.OFERTA, true));

        assertThatThrownBy(() -> parse(o, ParseGroup.OFERTA)).isInstanceOf(GroupParseFailedException.class);
    }

    @Test
    void floorSumFailingAfterReparseGivesFloorAreaDecision() {
        Ai ai = aiStillWrong(ParseGroup.WYMIARY);
        SheetParseOrchestrator o = orchestrator(new AtomicInteger(), ai,
                always(WymiaryFloorSum.CODE, ParseGroup.WYMIARY, true));

        ParseOutcome out = parse(o, ParseGroup.WYMIARY);

        assertThat(ai.calls.get()).isEqualTo(1);
        DecisionRequest d = out.decision().orElseThrow();
        assertThat(d.code()).isEqualTo("FLOOR_AREA");
        assertThat(d.group()).isEqualTo("WYMIARY");
        assertThat(d.details()).containsEntry("declared", BigDecimal.valueOf(100))
                .doesNotContainKey("categoryDifferences");
        assertThat(out.acceptedWithWarning()).isTrue();
    }

    @Test
    void floorSumPassingAfterReparseHasNoDecision() {
        Validator v = new Stub(WymiaryFloorSum.CODE, ParseGroup.WYMIARY, r -> r.diagnostics().stream()
                .anyMatch(d -> FIXED.equals(d.code()))
                        ? ValidationResult.pass(WymiaryFloorSum.CODE)
                        : failing(WymiaryFloorSum.CODE, "floor"));
        Ai ai = new Ai(AiReparseOutcome.success(new ParseResult(ParseGroup.WYMIARY, 1, true, null,
                List.of(new ParseModel.Diagnostic(FIXED, null, null, null)))));

        ParseOutcome out = parse(orchestrator(new AtomicInteger(), ai, v), ParseGroup.WYMIARY);

        assertThat(out.decision()).isEmpty();
        assertThat(out.parseMethod()).isEqualTo(ParseOutcome.AI);
        assertThat(out.acceptedWithWarning()).isFalse();
    }

    @Test
    void wymiaryStructuralFailureStillThrows() {
        Ai ai = new Ai(AiReparseOutcome.failed(AiReparseOutcome.NOT_OK));
        SheetParseOrchestrator o = new SheetParseOrchestrator((g, wb) -> result(g, false),
                new Validators(List.of(always(WymiaryFloorSum.CODE, ParseGroup.WYMIARY, true))), ai,
                Tolerances.defaults());

        assertThatThrownBy(() -> parse(o, ParseGroup.WYMIARY)).isInstanceOf(GroupParseFailedException.class);
    }

    @Test
    void wymiaryWithASecondFailingValidatorStillThrows() {
        SheetParseOrchestrator o = orchestrator(new AtomicInteger(), aiStillWrong(ParseGroup.WYMIARY),
                always(WymiaryFloorSum.CODE, ParseGroup.WYMIARY, true),
                always("wymiaryOther", ParseGroup.WYMIARY, true));

        assertThatThrownBy(() -> parse(o, ParseGroup.WYMIARY)).isInstanceOf(GroupParseFailedException.class);
    }

    @Test
    void scriptStepIsCalledOncePerParseAndItsFailureIsNotTurnedIntoADecision() {
        AtomicInteger runs = new AtomicInteger();
        Ai ai = new Ai(AiReparseOutcome.failed(AiReparseOutcome.CALL_FAILED));
        SheetParseOrchestrator o = orchestrator(runs, ai, always(WymiaryFloorSum.CODE, ParseGroup.WYMIARY, true));

        // the script result is structurally ok and the AI fails: the script result is the best one
        ParseOutcome out = parse(o, ParseGroup.WYMIARY);

        assertThat(runs.get()).isEqualTo(1);
        assertThat(ai.calls.get()).isEqualTo(1);
        assertThat(out.parseMethod()).isEqualTo(ParseOutcome.SCRIPT);
        assertThat(out.decision()).isPresent();
    }
}
