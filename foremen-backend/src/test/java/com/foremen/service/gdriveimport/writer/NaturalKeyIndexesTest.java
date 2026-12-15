package com.foremen.service.gdriveimport.writer;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.foremen.dao.model.ProcurementDocumentEntity;
import com.foremen.dao.model.ProcurementLineEntity;
import com.foremen.service.gdriveimport.parse.ParseModel.Annex;
import com.foremen.service.gdriveimport.parse.ParseModel.DeliveryRow;
import com.foremen.service.gdriveimport.parse.ParseModel.MaterialRow;
import com.foremen.service.gdriveimport.parse.ParseModel.Payment;
import com.foremen.service.gdriveimport.parse.ParseModel.Room;
import com.foremen.service.gdriveimport.parse.ParseModel.RoomMetrics;
import com.foremen.service.gdriveimport.writer.NaturalKeyIndexes.AssignmentItem;
import com.foremen.service.gdriveimport.writer.NaturalKeyIndexes.BarItem;
import com.foremen.service.gdriveimport.writer.NaturalKeyIndexes.WorkReportKey;

/** FOR-05-04c task 9.3 - the natural keys of Requirement 17.3. */
class NaturalKeyIndexesTest {

    @Test
    void roomsMatchByNormalizedName() {
        var index = new NaturalKeyIndexes.Rooms(List.of("Salon", "Łazienka 1"));
        RoomMetrics m = new RoomMetrics(null, null, null, null, null, null, null, null, null, null, null, null,
                null, null);
        assertThat(index.exists(new Room("salon", null, "B", 1, m))).isTrue();
        assertThat(index.exists(new Room("lazienka  1", null, "C", 1, m))).isTrue();
        assertThat(index.exists(new Room("kuchnia", null, "D", 1, m))).isFalse();
    }

    @Test
    void estimateAndTeamMatchById() {
        assertThat(new NaturalKeyIndexes.Estimate(List.of(1L, 2L)).exists(2L)).isTrue();
        assertThat(new NaturalKeyIndexes.Estimate(List.of(1L)).exists(3L)).isFalse();
        assertThat(new NaturalKeyIndexes.Estimate(List.of(1L)).exists(null)).isFalse();
        assertThat(new NaturalKeyIndexes.Team(List.of(7L)).exists(7L)).isTrue();
        assertThat(new NaturalKeyIndexes.Team(List.of(7L)).exists(8L)).isFalse();
    }

    @Test
    void annexesMatchByNumberStoredInNote() {
        var index = new NaturalKeyIndexes.Annexes(java.util.Arrays.asList("Dodatkowe: annex 2", "manual note", null));
        assertThat(index.exists(new Annex(2, null, true, null, null))).isTrue();
        assertThat(index.exists(new Annex(3, null, true, null, null))).isFalse();
    }

    @Test
    void scheduleMatchesBarByCategoryAndAssignmentByBarAndMember() {
        var index = new NaturalKeyIndexes.Schedule(List.of(new AssignmentItem(10L, 5L), new AssignmentItem(11L, null)));
        assertThat(index.exists(new BarItem(10L))).isTrue();
        assertThat(index.exists(new BarItem(11L))).isTrue();
        assertThat(index.exists(new BarItem(12L))).isFalse();
        assertThat(index.exists(new AssignmentItem(10L, 5L))).isTrue();
        assertThat(index.exists(new AssignmentItem(10L, 6L))).isFalse();
        assertThat(index.exists(new AssignmentItem(11L, 5L))).isFalse();
    }

    @Test
    void workReportsMatchByWorkerWorkItemAndPeriod() {
        LocalDate from = LocalDate.of(2026, 1, 5);
        LocalDate to = LocalDate.of(2026, 1, 9);
        var index = new NaturalKeyIndexes.WorkReports(List.of(new WorkReportKey(1L, 2L, from, to)));
        assertThat(index.exists(new WorkReportKey(1L, 2L, from, to))).isTrue();
        assertThat(index.exists(new WorkReportKey(1L, 2L, from, to.plusDays(1)))).isFalse();
        assertThat(index.exists(new WorkReportKey(9L, 2L, from, to))).isFalse();
    }

    @Test
    void materialsMatchBySupplierDateGrossAndDescriptionWithDateFallback() {
        LocalDate fallback = LocalDate.of(2026, 2, 1);
        ProcurementDocumentEntity doc = new ProcurementDocumentEntity();
        doc.setSupplierName("Leroy Merlin");
        doc.setInvoiceDate(fallback);
        doc.setDocumentTotal(new BigDecimal("123.4"));
        ProcurementLineEntity line = new ProcurementLineEntity();
        line.setRawName("Farba biała");
        doc.getLines().add(line);
        var index = new NaturalKeyIndexes.Materials(List.of(doc), fallback);

        assertThat(index.exists(row("leroy merlin", null, "123.40", "farba biala"))).isTrue();
        assertThat(index.exists(row("Leroy Merlin", fallback, "123.40", "Farba biała"))).isTrue();
        assertThat(index.exists(row("Leroy Merlin", fallback, "124.00", "Farba biała"))).isFalse();
        assertThat(index.exists(row("Castorama", fallback, "123.40", "Farba biała"))).isFalse();
    }

    @Test
    void paymentsMatchByTrancheLabel() {
        var index = new NaturalKeyIndexes.Payments(java.util.Arrays.asList("Plan: 30% | Zaliczka", null));
        Payment same = new Payment("Zaliczka", null, null, null, new BigDecimal("30.00"), null, 4);
        Payment other = new Payment("Etap 2", null, null, null, new BigDecimal("30"), null, 5);
        Payment noLabel = new Payment(null, null, null, null, null, null, 6);
        assertThat(index.exists(same)).isTrue();
        assertThat(index.exists(other)).isFalse();
        assertThat(index.exists(noLabel)).isFalse();
    }

    @Test
    void deliveriesMatchByOrderReferenceAndProductModel() {
        var index = NaturalKeyIndexes.Deliveries.of(List.<String[]>of(new String[] {"Zamówienie 3", "Kafel Opoczno X1"}));
        assertThat(index.exists(delivery("3", "Kafel", "Opoczno X1"))).isTrue();
        assertThat(index.exists(delivery("Zamówienie 3", "kafel", "opoczno x1"))).isTrue();
        assertThat(index.exists(delivery("4", "Kafel", "Opoczno X1"))).isFalse();
        assertThat(index.exists(delivery("3", "Fuga", null))).isFalse();
    }

    private static MaterialRow row(String shop, LocalDate date, String gross, String description) {
        return new MaterialRow(date, shop, description, new BigDecimal(gross), null, null, null, null, null, null, 1);
    }

    private static DeliveryRow delivery(String order, String product, String model) {
        return new DeliveryRow(order, null, null, null, null, null, product, null, model, null, null, null, null,
                null, null, null, null, null, null, null, 1);
    }
}
