package com.foremen.service.gdriveimport.decision;

import com.foremen.dao.model.DecisionEntity;
import com.foremen.dao.model.DecisionStatus;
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
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** FOR-05-04c task 21.1 - candidate builders and the reference readers. */
class DecisionCandidatesTest {

    private static final Tolerances TOL = Tolerances.defaults();

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static OfertaLine line(String qty, String price, String value) {
        return new OfertaLine("1", 1, "n", null, "m2", d(qty), d(price), d(value), null,
                null, null, null, null, null, null, null, null, null, null, 5);
    }

    private static OfertaData oferta(String declared, OfertaLine... lines) {
        return new OfertaData("p", declared == null ? null : d(declared), null, null, null,
                List.of(), List.of(lines), List.of());
    }

    private static SumaData suma(String netto) {
        return new SumaData(null, null, null, null, null, d(netto), null, null, List.of());
    }

    private static RoomMetrics area(String v) {
        return new RoomMetrics(d(v), null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    private static WymiaryData wymiary(String total, String... areas) {
        List<Room> rooms = new ArrayList<>();
        for (int i = 0; i < areas.length; i++) {
            rooms.add(new Room("r" + i, "r" + i, "B", 5, area(areas[i])));
        }
        return new WymiaryData(rooms, total == null ? null : area(total), null, null);
    }

    @Test
    void fourDistinctSources_recommendationTiesToPricedSum() {
        DodatkoweData dod = new DodatkoweData(List.of(new Annex(1, null, true, d("100"), List.of())));
        Result r = DecisionCandidates.buildEstimateTotal(
                oferta("1000", line("2", "300", "700")), suma("1500"), dod, TOL);

        assertThat(r.candidates()).extracting(DecisionCandidates.Candidate::code)
                .containsExactly("SUMA_NET_LESS_ANNEXES", "OFERTA_DECLARED_TOTAL", "OFERTA_LINES_SUM",
                        "OFERTA_PRICED_SUM");
        assertThat(r.candidates().get(0).value()).isEqualByComparingTo("1400");
        assertThat(r.recommendedCode()).isEqualTo("OFERTA_PRICED_SUM");
    }

    @Test
    void equalWithinTolerance_areMergedAndLargestGroupWins() {
        Result r = DecisionCandidates.buildEstimateTotal(
                oferta("1000.50", line("1", "700", "1000")), suma("1000"), null, TOL);

        assertThat(r.candidates()).hasSize(2);
        assertThat(r.candidates().get(0).codes())
                .containsExactly("SUMA_NET_LESS_ANNEXES", "OFERTA_DECLARED_TOTAL", "OFERTA_LINES_SUM");
        assertThat(r.recommendedCode()).isEqualTo("SUMA_NET_LESS_ANNEXES");
    }

    @Test
    void pricedSumIgnoresLinesWithoutContractQuantity() {
        Result r = DecisionCandidates.buildEstimateTotal(
                oferta(null, line("2", "10", "20"), line("0", "999", "0")), suma("500"), null, TOL);

        var priced = r.candidates().stream().filter(c -> c.hasCode("OFERTA_PRICED_SUM")).findFirst().orElseThrow();
        assertThat(priced.value()).isEqualByComparingTo("20");
        assertThat(r.candidates()).noneMatch(c -> c.hasCode("OFERTA_DECLARED_TOTAL"));
    }

    @Test
    void floorArea_recommendsRoomsSum() {
        Result r = DecisionCandidates.buildFloorArea(wymiary("60.00", "20.00", "30.00"), TOL);

        assertThat(r.candidates()).extracting(DecisionCandidates.Candidate::code)
                .containsExactly("WYMIARY_SHEET_TOTAL", "WYMIARY_ROOMS_SUM");
        assertThat(r.recommendedCode()).isEqualTo("WYMIARY_ROOMS_SUM");
    }

    @Test
    void floorArea_mergesWithinQuantityTolerance() {
        Result r = DecisionCandidates.buildFloorArea(wymiary("50.005", "20.00", "30.00"), TOL);

        assertThat(r.candidates()).hasSize(1);
        assertThat(r.candidates().get(0).codes()).containsExactly("WYMIARY_SHEET_TOTAL", "WYMIARY_ROOMS_SUM");
        assertThat(r.recommended().hasCode("WYMIARY_ROOMS_SUM")).isTrue();
    }

    @Test
    void references_readOnlyResolvedDecisionOfTheirCode() {
        DecisionEntity money = new DecisionEntity();
        money.setDecisionCode("ESTIMATE_TOTAL");
        money.setChosenValue(d("1234.5000"));
        assertThat(ReferenceTotal.of(money)).isNull();
        money.setStatus(DecisionStatus.RESOLVED);
        assertThat(ReferenceTotal.of(money)).isEqualByComparingTo("1234.50");
        assertThat(ReferenceFloorArea.of(money)).isNull();
        assertThat(ReferenceTotal.of(null)).isNull();

        DecisionEntity floor = new DecisionEntity();
        floor.setDecisionCode("FLOOR_AREA");
        floor.setStatus(DecisionStatus.RESOLVED);
        floor.setChosenValue(d("48.2"));
        assertThat(ReferenceFloorArea.of(floor)).isEqualByComparingTo("48.2");
    }
}
