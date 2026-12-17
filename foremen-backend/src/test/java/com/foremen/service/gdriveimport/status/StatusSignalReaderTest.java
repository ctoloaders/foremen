package com.foremen.service.gdriveimport.status;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel.*;
import com.foremen.service.gdriveimport.parse.ParseOutcome;
import com.foremen.service.gdriveimport.parse.ParseResult;
import com.foremen.service.gdriveimport.section.ParseCache;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.validate.ValidationResult;
import com.foremen.service.gdriveimport.validate.ValidationStatus;

/** FOR-05-04c task 22.1 - the signal definitions of design H1 over the real parse model. */
class StatusSignalReaderTest {

    private static final LocalDate REF = LocalDate.of(2026, 5, 10);
    private static final BigDecimal ONE = BigDecimal.ONE;

    private final StatusSignalReader reader = new StatusSignalReader();
    private final Map<ParseGroup, ParseOutcome> groups = new EnumMap<>(ParseGroup.class);

    private void put(ParseGroup g, ParseData data) {
        groups.put(g, ParseOutcome.unchecked(new ParseResult(g, 1, true, data, List.of())));
    }

    private StatusSignals read() {
        ParseCache cache = ParseCache.ofOutcomes(g -> {
            ParseOutcome o = groups.get(g);
            if (o == null) {
                throw new IllegalStateException("group failed: " + g);
            }
            return o;
        });
        return reader.read(new SectionContext(1L, 1L, 1L, null, cache, null, null, () -> false), REF);
    }

    private static Worker worker(String name, BigDecimal qty) {
        return new Worker(name, name, null, List.of(new WorkerLine("x", "m2", ONE, qty, null, 5)));
    }

    private static OfertaData oferta(BigDecimal contractTotal, BigDecimal progressTotal, BigDecimal progressQty) {
        OfertaLine line = new OfertaLine("1", 1, "n", "n", "m2", ONE, ONE, ONE, null, null, null, null, null,
                null, null, progressQty, null, null, null, 3);
        return new OfertaData("p", contractTotal, null, null, progressTotal, List.of(), List.of(line), List.of());
    }

    @Test
    void nothingReadableGivesEmptyGroupsRead() {
        StatusSignals s = read();
        assertThat(s.groupsRead()).isEmpty();
        assertThat(s.codes()).isEmpty();
    }

    /** FOR-05-04d: detection never uses the full (AI) loader and a failing detection gives no signal. */
    @Test
    void detectionUsesDetectionLoaderOnlyAndFailureGivesNoSignal() {
        java.util.concurrent.atomic.AtomicInteger full = new java.util.concurrent.atomic.AtomicInteger();
        ParseCache cache = ParseCache.ofOutcomes(g -> {
            full.incrementAndGet();
            throw new IllegalStateException("full path (AI) must not run");
        }, g -> {
            if (g == ParseGroup.WORKERS) {
                return ParseOutcome.unchecked(new ParseResult(g, 1, true,
                        new WorkersData(List.of(worker("Ivan", ONE)), List.of()), List.of()));
            }
            throw new IllegalStateException("seeded script failed: " + g);
        });
        StatusSignals s = reader.read(new SectionContext(1L, 1L, 1L, null, cache, null, null, () -> false), REF);
        assertThat(full.get()).isZero();
        assertThat(s.groupsRead()).containsExactly(ParseGroup.WORKERS);
        assertThat(s.s2MoneyReceived()).isFalse();
    }
    /** FOR-05-04d: cancel before the first group reads nothing; cancel between groups stops the rest. */
    @Test
    void cancelStopsReaderWithoutReadingRemainingGroups() {
        java.util.List<ParseGroup> loaded = new java.util.ArrayList<>();
        java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean(true);
        ParseCache cache = ParseCache.ofOutcomes(g -> {
            throw new IllegalStateException("full path must not run");
        }, g -> {
            loaded.add(g);
            if (loaded.size() == 2) {
                cancelled.set(true); // cancel arrives while the second group is read
            }
            throw new IllegalStateException("not read: " + g);
        });
        SectionContext before = new SectionContext(1L, 1L, 1L, null, cache, null, null, cancelled::get);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> reader.read(before, REF))
                .isInstanceOf(com.foremen.service.gdriveimport.section.JobCancelledException.class);
        assertThat(loaded).isEmpty();

        cancelled.set(false);
        SectionContext between = new SectionContext(1L, 1L, 1L, null, cache, null, null, cancelled::get);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> reader.read(between, REF))
                .isInstanceOf(com.foremen.service.gdriveimport.section.JobCancelledException.class);
        assertThat(loaded).containsExactly(ParseGroup.WORKERS, ParseGroup.OFERTA);
    }

    @Test
    void failedGroupGivesNoSignalAndIsNotRead() {
        put(ParseGroup.WORKERS, new WorkersData(List.of(worker("Ivan", ONE)), List.of()));
        StatusSignals s = read();
        assertThat(s.groupsRead()).containsExactly(ParseGroup.WORKERS);
        assertThat(s.s1Progress()).isTrue();
        assertThat(s.w2WorkersAssigned()).isTrue();
        assertThat(s.s2MoneyReceived()).isFalse();
    }

    @Test
    void s1FromOfertaProgress() {
        put(ParseGroup.OFERTA, oferta(null, null, ONE));
        assertThat(read().s1Progress()).isTrue();
        put(ParseGroup.OFERTA, oferta(null, ONE, null));
        assertThat(read().s1Progress()).isTrue();
        put(ParseGroup.OFERTA, oferta(null, BigDecimal.ZERO, BigDecimal.ZERO));
        assertThat(read().s1Progress()).isFalse();
    }

    @Test
    void workerWithZeroQtyIsAssignedButNotProgress() {
        put(ParseGroup.WORKERS, new WorkersData(List.of(worker("Ivan", BigDecimal.ZERO)), List.of()));
        StatusSignals s = read();
        assertThat(s.s1Progress()).isFalse();
        assertThat(s.w2WorkersAssigned()).isTrue();
    }

    @Test
    void s2AndW4FromRozliczenie() {
        PaymentAmounts amounts = new PaymentAmounts(null, null, null, null, ONE);
        Payment flagOnly = new Payment("a", amounts, Boolean.TRUE, null, null, null, 2);
        Payment paid = new Payment("b", amounts, new BigDecimal("100"), REF.minusDays(1), null, null, 3);
        put(ParseGroup.ROZLICZENIE, new RozliczenieData(null, List.of(flagOnly)));
        assertThat(read().s2MoneyReceived()).isFalse();
        put(ParseGroup.ROZLICZENIE, new RozliczenieData(null, List.of(paid)));
        StatusSignals s = read();
        assertThat(s.s2MoneyReceived()).isTrue();
        assertThat(s.w4PaymentDated()).isTrue();
        Payment future = new Payment("c", amounts, null, REF.plusDays(1), null, null, 4);
        put(ParseGroup.ROZLICZENIE, new RozliczenieData(
                new RozliczenieSummary(null, null, null, null, null, ONE, null), List.of(future)));
        s = read();
        assertThat(s.s2MoneyReceived()).isTrue();
        assertThat(s.w4PaymentDated()).isFalse();
    }

    @Test
    void s3NeedsActiveAnnexWithNonZeroLine() {
        AnnexLine line = new AnnexLine("1", "n", "n", "m2", ONE, ONE, ONE, null, 2);
        put(ParseGroup.DODATKOWE, new DodatkoweData(List.of(new Annex(1, null, Boolean.FALSE, null, List.of(line)))));
        assertThat(read().s3ActiveAnnex()).isFalse();
        put(ParseGroup.DODATKOWE, new DodatkoweData(List.of(new Annex(1, null, Boolean.TRUE, null, List.of()))));
        assertThat(read().s3ActiveAnnex()).isFalse();
        put(ParseGroup.DODATKOWE, new DodatkoweData(List.of(new Annex(1, null, Boolean.TRUE, null, List.of(line)))));
        assertThat(read().s3ActiveAnnex()).isTrue();
    }

    @Test
    void s4NeedsGrossAndDateOnOrBeforeReference() {
        MaterialRow onRef = new MaterialRow(REF, null, null, ONE, null, null, null, null, null, null, 2);
        MaterialRow future = new MaterialRow(REF.plusDays(1), null, null, ONE, null, null, null, null, null, null, 3);
        MaterialRow noDate = new MaterialRow(null, null, null, ONE, null, null, null, null, null, null, 4);
        put(ParseGroup.MATERIALS, new MaterialsData(List.of(
                new MaterialsSheet("CONSTRUCTION", "s", null, null, List.of(future, noDate)))));
        assertThat(read().s4PurchasesMade()).isFalse();
        put(ParseGroup.MATERIALS, new MaterialsData(List.of(
                new MaterialsSheet("FINISHING", "s", null, null, List.of(future, onRef)))));
        assertThat(read().s4PurchasesMade()).isTrue();
    }

    @Test
    void s5FromDeliveredStatus() {
        put(ParseGroup.DOSTAW, new DostawData("A", List.of(delivery("Zamówione"))));
        assertThat(read().s5DeliveriesReceived()).isFalse();
        put(ParseGroup.DOSTAW, new DostawData("A", List.of(delivery("Zamówione"), delivery(" DOSTARCZONE "))));
        assertThat(read().s5DeliveriesReceived()).isTrue();
    }

    private static DeliveryRow delivery(String status) {
        return new DeliveryRow(null, null, null, status, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, 2);
    }

    @Test
    void w1NeedsEarliestStartOnOrBeforeReference() {
        put(ParseGroup.HARMONOGRAM_PRAC, schedule(REF.plusDays(1)));
        assertThat(read().w1ScheduleExists()).isFalse();
        put(ParseGroup.HARMONOGRAM_PRAC, schedule(REF));
        assertThat(read().w1ScheduleExists()).isTrue();
    }

    private static HarmonogramPracData schedule(LocalDate start) {
        ScheduleCategory c = new ScheduleCategory(1, "c", null, null, null, null, null, null, start, start.plusDays(3));
        return new HarmonogramPracData("p", null, null, null, List.of(c), List.of());
    }

    @Test
    void w3NeedsBothContractsAndNoFailedOfertaValidator() {
        RozliczenieData roz = new RozliczenieData(
                new RozliczenieSummary(new BigDecimal("1000"), null, null, null, null, null, null), List.of());
        put(ParseGroup.ROZLICZENIE, roz);
        put(ParseGroup.OFERTA, oferta(new BigDecimal("1000"), null, null));
        assertThat(read().w3EstimateApproved()).isTrue();

        put(ParseGroup.OFERTA, oferta(null, null, null));
        assertThat(read().w3EstimateApproved()).isFalse();

        ValidationResult fail = new ValidationResult("ofertaVsSumaTotal", ValidationStatus.FAIL, "mismatch", List.of());
        groups.put(ParseGroup.OFERTA, new ParseOutcome(
                new ParseResult(ParseGroup.OFERTA, 1, true, oferta(new BigDecimal("1000"), null, null), List.of()),
                ParseOutcome.SCRIPT, List.of(fail), List.of(), true, null));
        assertThat(read().w3EstimateApproved()).isFalse();
    }
}
