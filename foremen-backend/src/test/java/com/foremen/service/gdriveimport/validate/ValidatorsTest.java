package com.foremen.service.gdriveimport.validate;

import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel.*;
import com.foremen.service.gdriveimport.parse.ParseResult;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** FOR-05-04b task 3.5 - the nine validators of design B4. */
class ValidatorsTest {

    static final Tolerances TOL = Tolerances.defaults();

    static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    static ValidationContext ctx(ParseData... data) {
        Map<ParseGroup, ParseResult> m = new java.util.HashMap<>();
        for (ParseData p : data) {
            ParseGroup g = switch (p) {
                case WymiaryData x -> ParseGroup.WYMIARY;
                case SumaData x -> ParseGroup.SUMA;
                case OfertaData x -> ParseGroup.OFERTA;
                case DodatkoweData x -> ParseGroup.DODATKOWE;
                case HarmonogramPracData x -> ParseGroup.HARMONOGRAM_PRAC;
                case WorkersData x -> ParseGroup.WORKERS;
                case MaterialsData x -> ParseGroup.MATERIALS;
                case RozliczenieData x -> ParseGroup.ROZLICZENIE;
                case DostawData x -> ParseGroup.DOSTAW;
            };
            m.put(g, new ParseResult(g, 1, true, p, List.of()));
        }
        return new ValidationContext(m, TOL);
    }

    static OfertaLine line(String lp, int cat, String nameRu, String value, String progressQty) {
        return new OfertaLine(lp, cat, "pl", nameRu, "m2", null, null, d(value), null, null, null, null, null,
                null, null, progressQty == null ? null : d(progressQty), null, null, null, 1);
    }

    static SumaData suma(String netto, SumaCategory... cats) {
        return new SumaData(null, null, null, null, null, d(netto), null, null, List.of(cats));
    }

    static SumaCategory sumaCat(int no, String netto) {
        return new SumaCategory(no, "c" + no, d(netto), null, null, 5);
    }

    static OfertaData oferta(String contractTotal, List<OfertaCategory> cats, OfertaLine... lines) {
        return new OfertaData(null, contractTotal == null ? null : d(contractTotal), null, null, null,
                cats, List.of(lines), null);
    }

    @Test
    void ofertaVsSumaTotal_passes_and_subtracts_active_annexes() {
        Annex active = new Annex(1, null, true, d("100"), List.of());
        Annex inactive = new Annex(2, null, false, d("500"), List.of());
        ValidationContext c = ctx(
                oferta("1000", List.of(), line("1", 1, "a", "600", null), line("2", 1, "b", "400", null)),
                suma("1100"), new DodatkoweData(List.of(active, inactive)));
        assertThat(new OfertaVsSumaTotal().validate(c).status()).isEqualTo(ValidationStatus.PASS);
    }

    @Test
    void ofertaVsSumaTotal_fails_when_lines_do_not_add_up() {
        ValidationContext c = ctx(oferta("1000", List.of(), line("1", 1, "a", "900", null)), suma("1000"));
        ValidationResult r = new OfertaVsSumaTotal().validate(c);
        assertThat(r.status()).isEqualTo(ValidationStatus.FAIL);
        assertThat(r.mismatches()).extracting(ValidationResult.Mismatch::subject).containsExactly("linesSum");
    }

    @Test
    void ofertaVsSumaTotal_warns_when_suma_missing() {
        ValidationResult r = new OfertaVsSumaTotal().validate(ctx(oferta("1", List.of())));
        assertThat(r.status()).isEqualTo(ValidationStatus.WARN);
        assertThat(r.messageCode()).isEqualTo("inputMissing:SUMA");
    }

    @Test
    void ofertaVsSumaCategories_flags_the_category_that_differs() {
        ValidationContext c = ctx(
                oferta(null, List.of(), line("1", 1, "a", "100", null), line("2", 2, "b", "50", null)),
                suma("150", sumaCat(1, "100"), sumaCat(2, "80")));
        ValidationResult r = new OfertaVsSumaCategories().validate(c);
        assertThat(r.status()).isEqualTo(ValidationStatus.FAIL);
        assertThat(r.mismatches()).extracting(ValidationResult.Mismatch::subject).containsExactly("category:2");
    }

    @Test
    void ofertaVsSumaCategories_accepts_final_value() {
        OfertaCategory cat = new OfertaCategory(1, "c", null, d("100"), d("20"), d("120"), null, 3);
        ValidationContext c = ctx(oferta(null, List.of(cat)), suma("120", sumaCat(1, "120")));
        assertThat(new OfertaVsSumaCategories().validate(c).status()).isEqualTo(ValidationStatus.PASS);
    }

    @Test
    void wymiaryFloorSum_uses_quantity_tolerance() {
        Room r1 = new Room("a", null, "B", 1, metrics("10.50"));
        Room r2 = new Room("b", null, "C", 1, metrics("5.25"));
        assertThat(new WymiaryFloorSum().validate(ctx(new WymiaryData(List.of(r1, r2), metrics("15.76"), null, null)))
                .status()).isEqualTo(ValidationStatus.PASS);
        assertThat(new WymiaryFloorSum().validate(ctx(new WymiaryData(List.of(r1, r2), metrics("15.77"), null, null)))
                .status()).isEqualTo(ValidationStatus.FAIL);
    }

    static RoomMetrics metrics(String floor) {
        return new RoomMetrics(d(floor), null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    @Test
    void workerSheetTotals_fails_when_total_excludes_a_fuel_line() {
        Worker ruslan = new Worker("Руслан", "Руслан", d("1000"), List.of(
                new WorkerLine("Плитка", "m2", d("50"), d("20"), d("1000"), 3),
                new WorkerLine("Топливо", null, null, null, d("120"), 4)));
        Worker ok = new Worker("Иван", "Иван", d("100"), List.of(
                new WorkerLine("Работа", "h", d("10"), d("10"), null, 3)));
        ValidationResult r = new WorkerSheetTotals().validate(ctx(new WorkersData(List.of(ruslan, ok), List.of())));
        assertThat(r.status()).isEqualTo(ValidationStatus.FAIL);
        assertThat(r.mismatches()).hasSize(1);
        assertThat(r.mismatches().get(0).subject()).isEqualTo("worker:Руслан");
        assertThat(r.mismatches().get(0).difference()).isEqualByComparingTo("120");
    }

    @Test
    void workerQtyVsProgress_only_warns_and_never_reparses() {
        Worker w = new Worker("A", "A", null, List.of(new WorkerLine("Плитка", "m2", null, d("12"), null, 3)));
        ValidationContext c = ctx(new WorkersData(List.of(w), List.of()),
                oferta(null, List.of(), line("1", 1, "плитка", "0", "10")));
        WorkerQtyVsProgress v = new WorkerQtyVsProgress();
        assertThat(v.validate(c).status()).isEqualTo(ValidationStatus.WARN);
        assertThat(v.reparseGroup()).isNull();
    }

    @Test
    void harmonogramVsSuma_compares_contract_or_total() {
        ScheduleCategory ok = new ScheduleCategory(1, "c", d("100"), null, null, null, null, null, null, null);
        ScheduleCategory bad = new ScheduleCategory(2, "c", d("70"), d("10"), d("80"), null, null, null, null, null);
        ValidationResult r = new HarmonogramVsSuma().validate(ctx(
                new HarmonogramPracData(null, null, null, null, List.of(ok, bad), null),
                suma("200", sumaCat(1, "100"), sumaCat(2, "90"))));
        assertThat(r.status()).isEqualTo(ValidationStatus.FAIL);
        assertThat(r.mismatches()).extracting(ValidationResult.Mismatch::subject).containsExactly("category:2");
    }

    @Test
    void annexSums_checks_active_annexes_only() {
        AnnexLine l = new AnnexLine("1", "a", null, null, null, null, d("100"), null, 5);
        Annex bad = new Annex(1, null, true, d("150"), List.of(l));
        Annex inactive = new Annex(4, null, false, d("3788.95"), List.of());
        ValidationResult r = new AnnexSums().validate(ctx(new DodatkoweData(List.of(bad, inactive))));
        assertThat(r.mismatches()).extracting(ValidationResult.Mismatch::subject).containsExactly("annex:1");
        assertThat(new AnnexSums().validate(ctx(new DodatkoweData(List.of(inactive)))).status())
                .isEqualTo(ValidationStatus.PASS);
    }

    @Test
    void rozliczenieTotals_sum_of_payments_vs_summary() {
        Payment p1 = payment("100");
        Payment p2 = payment("50.50");
        RozliczenieSummary s = new RozliczenieSummary(null, null, null, null, d("150.50"), null, null);
        assertThat(new RozliczenieTotals().validate(ctx(new RozliczenieData(s, List.of(p1, p2)))).status())
                .isEqualTo(ValidationStatus.PASS);
        assertThat(new RozliczenieTotals().validate(ctx(new RozliczenieData(s, List.of(p1)))).status())
                .isEqualTo(ValidationStatus.FAIL);
    }

    static Payment payment(String total) {
        return new Payment("p", new PaymentAmounts(null, null, null, null, d(total)), null, null, null, null, 1);
    }

    @Test
    void materialsTotal_per_sheet() {
        MaterialRow r = new MaterialRow(null, null, null, d("40"), null, null, null, null, null, null, 7);
        MaterialRow r2 = new MaterialRow(null, null, null, d("60"), null, null, null, null, null, null, 8);
        MaterialsSheet ok = new MaterialsSheet("CONSTRUCTION", "Mat. budowlane", d("100"), null, List.of(r, r2));
        MaterialsSheet bad = new MaterialsSheet("FINISHING", "Mat. wykończeniowe", d("90"), null, List.of(r, r2));
        ValidationResult res = new MaterialsTotal().validate(ctx(new MaterialsData(List.of(ok, bad))));
        assertThat(res.status()).isEqualTo(ValidationStatus.FAIL);
        assertThat(res.mismatches()).extracting(ValidationResult.Mismatch::subject)
                .containsExactly("sheet:Mat. wykończeniowe");
    }

    @Test
    void registry_picks_validators_by_owner_and_reparse_groups() {
        Validators reg = new Validators(List.of(new OfertaVsSumaTotal(), new OfertaVsSumaCategories(),
                new WymiaryFloorSum(), new WorkerSheetTotals(), new WorkerQtyVsProgress(), new HarmonogramVsSuma(),
                new AnnexSums(), new RozliczenieTotals(), new MaterialsTotal()));
        assertThat(reg.all()).hasSize(9);
        assertThat(reg.ownedBy(ParseGroup.OFERTA)).hasSize(2);
        ValidationContext c = ctx(oferta("1000", List.of(), line("1", 1, "a", "900", null)), suma("1000"));
        List<ValidationResult> results = reg.run(ParseGroup.OFERTA, c);
        assertThat(reg.reparseGroups(results)).containsExactly(ParseGroup.OFERTA);
    }
}
