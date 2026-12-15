package com.foremen.service.gdriveimport.decision;

import com.foremen.dao.model.DecisionEntity;
import com.foremen.dao.model.DecisionStatus;
import com.foremen.service.gdriveimport.decision.DecisionCandidates.Candidate;
import com.foremen.service.gdriveimport.decision.DecisionCandidates.Result;
import com.foremen.service.gdriveimport.parse.ParseModel.Annex;
import com.foremen.service.gdriveimport.parse.ParseModel.DodatkoweData;
import com.foremen.service.gdriveimport.parse.ParseModel.OfertaData;
import com.foremen.service.gdriveimport.parse.ParseModel.OfertaLine;
import com.foremen.service.gdriveimport.parse.ParseModel.Room;
import com.foremen.service.gdriveimport.parse.ParseModel.RoomMetrics;
import com.foremen.service.gdriveimport.parse.ParseModel.SumaData;
import com.foremen.service.gdriveimport.parse.ParseModel.WymiaryData;
import com.foremen.service.gdriveimport.validate.Tolerances;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Tag;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * FOR-05-04c task 21.2 - Property 10 (candidates come from the parsed figures, are distinct and include the
 * recommendation) and Property 11 (applying a decision changes the reference figure only).
 *
 * <p>Feature: FOR-05-04c-gdrive-import-scripts-and-section-actions, Properties 10 and 11
 *
 * <p><b>Validates: Requirements 24.3, 24.4, 24.14, 25.5, 25.10, 25.11</b>
 */
@Tag("Feature: FOR-05-04c-gdrive-import-scripts-and-section-actions, Property 10")
@Tag("Feature: FOR-05-04c-gdrive-import-scripts-and-section-actions, Property 11")
class DecisionCandidatesPropertyTest {

    private static final Tolerances TOL = Tolerances.defaults();

    record Money(BigDecimal declared, BigDecimal netto, BigDecimal annex, List<OfertaLine> lines) {
    }

    // ---------------------------------------------------------------- generators

    /** Small value range so that equal-within-tolerance cases occur often. */
    private static Arbitrary<BigDecimal> amount() {
        return Arbitraries.integers().between(0, 40).map(c -> BigDecimal.valueOf(c * 50L, 2));
    }

    private static Arbitrary<OfertaLine> lineArb() {
        Arbitrary<BigDecimal> qty = Arbitraries.integers().between(0, 4).map(BigDecimal::valueOf);
        Arbitrary<BigDecimal> price = Arbitraries.integers().between(0, 3).map(BigDecimal::valueOf);
        Arbitrary<BigDecimal> value = Arbitraries.integers().between(0, 6).map(BigDecimal::valueOf);
        return Combinators.combine(qty, price, value).as(DecisionCandidatesPropertyTest::line);
    }

    @Provide
    Arbitrary<Money> money() {
        Arbitrary<BigDecimal> declared = amount().injectNull(0.25);
        return Combinators.combine(declared, amount(), amount(), lineArb().list().ofMaxSize(4))
                .as(Money::new);
    }

    @Provide
    Arbitrary<WymiaryData> wymiary() {
        Arbitrary<BigDecimal> area = Arbitraries.integers().between(0, 30).map(c -> BigDecimal.valueOf(c * 5L, 2));
        return Combinators.combine(area.injectNull(0.2), area.list().ofMaxSize(5)).as((total, areas) -> {
            List<Room> rooms = new ArrayList<>();
            for (int i = 0; i < areas.size(); i++) {
                rooms.add(new Room("r" + i, "r" + i, "B", 5, metrics(areas.get(i))));
            }
            return new WymiaryData(rooms, total == null ? null : metrics(total), null, null);
        });
    }

    // ---------------------------------------------------------------- Property 10

    @Property
    void estimateCandidates_areComputedFromFigures_distinct_andRecommendationIsMajority(
            @ForAll("money") Money m) {
        OfertaData oferta = oferta(m);
        SumaData suma = suma(m.netto());
        DodatkoweData dod = dod(m.annex());

        BigDecimal sumaLessAnnex = m.netto().subtract(m.annex());
        BigDecimal linesSum = BigDecimal.ZERO;
        BigDecimal priced = BigDecimal.ZERO;
        for (OfertaLine l : m.lines()) {
            linesSum = linesSum.add(l.value());
            if (l.qty().signum() > 0) {
                priced = priced.add(l.qty().multiply(l.price()));
            }
        }
        List<BigDecimal> sources = new ArrayList<>(List.of(sumaLessAnnex));
        if (m.declared() != null) {
            sources.add(m.declared());
        }
        sources.add(linesSum);
        sources.add(priced);

        Result r = DecisionCandidates.buildEstimateTotal(oferta, suma, dod, TOL);

        // every source figure is represented by exactly one candidate, and every candidate value is a source figure
        assertThat(r.candidates().stream().mapToInt(c -> c.codes().size()).sum()).isEqualTo(sources.size());
        for (Candidate c : r.candidates()) {
            assertThat(sources).anyMatch(s -> s.compareTo(c.value()) == 0);
        }
        // distinct: no two candidates are equal within the base tolerance
        assertDistinct(r.candidates(), TOL::moneyEqual);
        // the recommendation is one of the candidates, backed by the largest group
        assertThat(r.candidates()).contains(r.recommended());
        int max = r.candidates().stream().mapToInt(c -> c.codes().size()).max().orElseThrow();
        assertThat(r.recommended().codes()).hasSize(max);
        // ties go to the group carrying OFERTA_PRICED_SUM
        boolean pricedInTop = r.candidates().stream()
                .anyMatch(c -> c.codes().size() == max && c.hasCode(DecisionCandidates.OFERTA_PRICED_SUM));
        if (pricedInTop) {
            assertThat(r.recommended().hasCode(DecisionCandidates.OFERTA_PRICED_SUM)).isTrue();
        }
    }

    @Property
    void floorAreaCandidates_areSheetTotalAndRoomsSum_andRecommendRoomsSum(@ForAll("wymiary") WymiaryData w) {
        BigDecimal roomsSum = w.rooms().stream().map(r -> r.metrics().floorArea())
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        Result r = DecisionCandidates.buildFloorArea(w, TOL);

        boolean hasTotal = w.totals() != null && w.totals().floorArea() != null;
        assertThat(r.candidates().stream().mapToInt(c -> c.codes().size()).sum()).isEqualTo(hasTotal ? 2 : 1);
        assertThat(r.candidates()).allSatisfy(c -> assertThat(c.codes())
                .isSubsetOf(DecisionCandidates.WYMIARY_SHEET_TOTAL, DecisionCandidates.WYMIARY_ROOMS_SUM));
        var roomsCandidate = r.candidates().stream()
                .filter(c -> c.hasCode(DecisionCandidates.WYMIARY_ROOMS_SUM)).findFirst().orElseThrow();
        assertThat(roomsCandidate.value()).isEqualByComparingTo(
                roomsCandidate.hasCode(DecisionCandidates.WYMIARY_SHEET_TOTAL) && roomsCandidate.codes().get(0)
                        .equals(DecisionCandidates.WYMIARY_SHEET_TOTAL) ? w.totals().floorArea() : roomsSum);
        if (hasTotal) {
            boolean merged = TOL.quantityEqual(w.totals().floorArea(), roomsSum);
            assertThat(r.candidates()).hasSize(merged ? 1 : 2);
        }
        assertDistinct(r.candidates(), TOL::quantityEqual);
        assertThat(r.recommended().hasCode(DecisionCandidates.WYMIARY_ROOMS_SUM)).isTrue();
        assertThat(r.candidates()).contains(r.recommended());
    }

    // ---------------------------------------------------------------- Property 11

    @Property
    void applyingEstimateDecision_changesOnlyTheReferenceTotal(@ForAll("money") Money m) {
        OfertaData oferta = oferta(m);
        List<OfertaLine> before = List.copyOf(oferta.lines());

        Result r = DecisionCandidates.buildEstimateTotal(oferta, suma(m.netto()), dod(m.annex()), TOL);

        for (Candidate chosen : r.candidates()) {
            DecisionEntity d = resolved(DecisionCandidates.ESTIMATE_TOTAL, chosen.value());
            assertThat(ReferenceTotal.of(d)).isEqualByComparingTo(chosen.value());
            assertThat(ReferenceFloorArea.of(d)).isNull();
            // planned lines are untouched by building candidates and by applying the decision
            assertThat(oferta.lines()).containsExactlyElementsOf(before);
        }
    }

    @Property
    void applyingFloorAreaDecision_changesOnlyTheReferenceFloorArea(@ForAll("wymiary") WymiaryData w) {
        List<Room> before = List.copyOf(w.rooms());

        Result r = DecisionCandidates.buildFloorArea(w, TOL);

        for (Candidate chosen : r.candidates()) {
            DecisionEntity d = resolved(DecisionCandidates.FLOOR_AREA, chosen.value());
            assertThat(ReferenceFloorArea.of(d)).isEqualByComparingTo(chosen.value());
            assertThat(ReferenceTotal.of(d)).isNull();
            assertThat(w.rooms()).containsExactlyElementsOf(before);
        }
    }

    // ---------------------------------------------------------------- helpers

    private static void assertDistinct(List<Candidate> candidates,
                                       java.util.function.BiPredicate<BigDecimal, BigDecimal> equal) {
        for (int i = 0; i < candidates.size(); i++) {
            for (int j = i + 1; j < candidates.size(); j++) {
                assertThat(equal.test(candidates.get(i).value(), candidates.get(j).value()))
                        .as("candidates %s and %s", candidates.get(i), candidates.get(j)).isFalse();
            }
        }
    }

    private static DecisionEntity resolved(String code, BigDecimal value) {
        DecisionEntity d = new DecisionEntity();
        d.setDecisionCode(code);
        d.setStatus(DecisionStatus.RESOLVED);
        d.setChosenValue(value);
        return d;
    }

    private static OfertaLine line(BigDecimal qty, BigDecimal price, BigDecimal value) {
        return new OfertaLine("1", 1, "n", null, "m2", qty, price, value, null,
                null, null, null, null, null, null, null, null, null, null, 5);
    }

    private static OfertaData oferta(Money m) {
        return new OfertaData("p", m.declared(), null, null, null, List.of(), m.lines(), List.of());
    }

    private static SumaData suma(BigDecimal netto) {
        return new SumaData(null, null, null, null, null, netto, null, null, List.of());
    }

    private static DodatkoweData dod(BigDecimal annex) {
        return new DodatkoweData(List.of(new Annex(1, null, true, annex, List.of())));
    }

    private static RoomMetrics metrics(BigDecimal area) {
        return new RoomMetrics(area, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }
}
