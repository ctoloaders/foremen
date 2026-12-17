package com.foremen.service.gdriveimport.parse;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * FOR-05-04b (design B3) - records of the parser contract. One record per {@code data} object of a
 * group. Schema rules:
 * <ul>
 *   <li>a property marked {@code required} must be present in the JSON (it may still be {@code null}
 *       when the sheet cell was empty); a missing required property fails the read;</li>
 *   <li>top-level lists are required, nested optional lists default to empty;</li>
 *   <li>unknown properties are ignored, so a script may add fields without a Java change
 *       (the {@code vat} of Suma, {@code changeTotal} of Oferta, ...);</li>
 *   <li>every record that came from a sheet row keeps {@code row} (1-based) for the report.</li>
 * </ul>
 * Money and quantities are {@link BigDecimal}; dates are ISO strings read as {@link LocalDate}.
 */
public final class ParseModel {

    private ParseModel() {
    }

    /** Marker of the {@code data} object of one group. */
    public sealed interface ParseData permits WymiaryData, SumaData, OfertaData, DodatkoweData,
            HarmonogramPracData, WorkersData, MaterialsData, RozliczenieData, DostawData {
    }

    /** One entry of the envelope {@code diagnostics} array. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Diagnostic(
            @JsonProperty(value = "code", required = true) String code,
            String sheet,
            String cell,
            String detail) {
    }

    private static <T> List<T> orEmpty(List<T> list) {
        return list == null ? List.of() : List.copyOf(list);
    }

    private static <T> List<T> mandatory(List<T> list, String name) {
        if (list == null) {
            throw new IllegalArgumentException("'" + name + "' must be an array, got null");
        }
        return List.copyOf(list);
    }

    // ------------------------------------------------------------------ WYMIARY

    /** Room metrics of one column (or the totals column). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RoomMetrics(
            BigDecimal floorArea, BigDecimal wallArea, BigDecimal perimeter,
            BigDecimal doorCount, BigDecimal doorHeight, BigDecimal doorWidth, BigDecimal doorArea,
            BigDecimal missingWall, BigDecimal missingFinish,
            BigDecimal windowHeight, BigDecimal windowWidth, BigDecimal windowArea,
            BigDecimal innerCorners, BigDecimal ceilingHeight) {
    }

    /** A room with data. {@code name} is unique in the workbook ("salon 2", "Room 3"). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Room(
            @JsonProperty(value = "name", required = true) String name,
            String rawName,
            @JsonProperty(value = "column", required = true) String column,
            Integer row,
            @JsonProperty(value = "metrics", required = true) RoomMetrics metrics) {
    }

    /** A room column of the header; {@code empty} columns carry no data and produce no room. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RoomColumn(
            @JsonProperty(value = "name", required = true) String name,
            @JsonProperty(value = "column", required = true) String column,
            boolean empty) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record WymiaryData(
            @JsonProperty(value = "rooms", required = true) List<Room> rooms,
            @JsonProperty(value = "totals", required = true) RoomMetrics totals,
            List<RoomColumn> roomColumns,
            List<String> unmappedMetrics) implements ParseData {
        public WymiaryData {
            rooms = mandatory(rooms, "rooms");
            roomColumns = orEmpty(roomColumns);
            unmappedMetrics = orEmpty(unmappedMetrics);
        }
    }

    // ------------------------------------------------------------------ SUMA

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SumaCategory(
            @JsonProperty(value = "no", required = true) Integer no,
            @JsonProperty(value = "name", required = true) String name,
            BigDecimal netto, BigDecimal vat, BigDecimal brutto, Integer row) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SumaData(
            String projectName, String version, LocalDate date, LocalDate validUntil,
            BigDecimal vatRate, BigDecimal netto, BigDecimal vat, BigDecimal brutto,
            @JsonProperty(value = "categories", required = true) List<SumaCategory> categories)
            implements ParseData {
        public SumaData {
            categories = mandatory(categories, "categories");
        }
    }

    // ------------------------------------------------------------------ OFERTA

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OfertaCategory(
            @JsonProperty(value = "no", required = true) Integer no,
            String name, String nameRu,
            BigDecimal contractValue, BigDecimal changeValue, BigDecimal finalValue,
            BigDecimal progressValue, Integer row) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OfertaLine(
            @JsonProperty(value = "lp", required = true) String lp,
            Integer category, String namePl, String nameRu, String unit,
            BigDecimal qty, BigDecimal price, BigDecimal value, String comment,
            BigDecimal changeQty, BigDecimal changePrice, BigDecimal changeValue, String changeComment,
            BigDecimal finalQty, BigDecimal finalValue,
            BigDecimal progressQty, BigDecimal progressPct, BigDecimal progressValue,
            Map<String, BigDecimal> roomQty,
            @JsonProperty(value = "row", required = true) Integer row) {
        public OfertaLine {
            roomQty = roomQty == null ? Map.of() : Map.copyOf(roomQty);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OfertaRoomColumn(
            @JsonProperty(value = "name", required = true) String name,
            @JsonProperty(value = "column", required = true) String column) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OfertaData(
            String projectName,
            BigDecimal contractTotal, BigDecimal changeTotal, BigDecimal finalTotal, BigDecimal progressTotal,
            @JsonProperty(value = "categories", required = true) List<OfertaCategory> categories,
            @JsonProperty(value = "lines", required = true) List<OfertaLine> lines,
            List<OfertaRoomColumn> roomColumns) implements ParseData {
        public OfertaData {
            categories = mandatory(categories, "categories");
            lines = mandatory(lines, "lines");
            roomColumns = orEmpty(roomColumns);
        }
    }

    // ------------------------------------------------------------------ DODATKOWE

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AnnexLine(
            String lp, String namePl, String nameRu, String unit,
            BigDecimal qty, BigDecimal price, BigDecimal value, String comment, Integer row) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Annex(
            @JsonProperty(value = "no", required = true) Integer no,
            LocalDate date,
            /* the cached value of the checkbox; null when the flag cell was empty */
            Boolean active,
            BigDecimal declaredSum,
            List<AnnexLine> lines) {
        public Annex {
            lines = orEmpty(lines);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record DodatkoweData(
            @JsonProperty(value = "annexes", required = true) List<Annex> annexes) implements ParseData {
        public DodatkoweData {
            annexes = mandatory(annexes, "annexes");
        }
    }

    // ------------------------------------------------------------------ HARMONOGRAM_PRAC

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ScheduleCategory(
            @JsonProperty(value = "no", required = true) Integer no,
            String name,
            BigDecimal contract, BigDecimal changes, BigDecimal total,
            BigDecimal progressPct, BigDecimal progressValue, BigDecimal days,
            LocalDate start, LocalDate end,
            /* the sheet row of the category; used by the report entries of the schedule writer */
            Integer row) {
        /** Without the sheet row (tests and callers that do not know it). */
        public ScheduleCategory(Integer no, String name, BigDecimal contract, BigDecimal changes, BigDecimal total,
                                BigDecimal progressPct, BigDecimal progressValue, BigDecimal days,
                                LocalDate start, LocalDate end) {
            this(no, name, contract, changes, total, progressPct, progressValue, days, start, end, null);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GanttDay(Integer categoryNo, LocalDate from, LocalDate to) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record HarmonogramPracData(
            String projectName, LocalDate start, LocalDate deadline, BigDecimal capacityPerDay,
            @JsonProperty(value = "categories", required = true) List<ScheduleCategory> categories,
            List<GanttDay> ganttDays) implements ParseData {
        public HarmonogramPracData {
            categories = mandatory(categories, "categories");
            ganttDays = orEmpty(ganttDays);
        }
    }

    // ------------------------------------------------------------------ WORKERS

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record WorkerLine(
            String nameRu, String unit, BigDecimal price, BigDecimal qty, BigDecimal sum, Integer row) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Worker(
            @JsonProperty(value = "name", required = true) String name,
            String sheet, BigDecimal total, List<WorkerLine> lines) {
        public Worker {
            lines = orEmpty(lines);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record WorkersData(
            @JsonProperty(value = "workers", required = true) List<Worker> workers,
            List<String> namesWithoutSheet) implements ParseData {
        public WorkersData {
            workers = mandatory(workers, "workers");
            namesWithoutSheet = orEmpty(namesWithoutSheet);
        }
    }

    // ------------------------------------------------------------------ MATERIALS

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MaterialRow(
            LocalDate date, String shop, String description,
            BigDecimal purchaseGross, BigDecimal purchaseVat, BigDecimal net,
            BigDecimal saleVat, BigDecimal saleGross, String link, String comment, Integer row) {
    }

    /** The three sum cells of the sheet's sum row. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MaterialsTotals(BigDecimal purchaseGross, BigDecimal net, BigDecimal saleGross) {
    }

    /**
     * One materials sheet. {@code kind} is {@code CONSTRUCTION} or {@code FINISHING}; {@code total}
     * is the gross purchase total of the sum row.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MaterialsSheet(
            String kind, String sheet, BigDecimal total, MaterialsTotals totals,
            @JsonProperty(value = "rows", required = true) List<MaterialRow> rows) {
        public MaterialsSheet {
            rows = mandatory(rows, "rows");
        }
    }

    /** The script wraps the sheets it found under {@code data.sheets}. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MaterialsData(
            @JsonProperty(value = "sheets", required = true) List<MaterialsSheet> sheets) implements ParseData {
        public MaterialsData {
            sheets = mandatory(sheets, "sheets");
        }
    }

    // ------------------------------------------------------------------ ROZLICZENIE

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RozliczenieSummary(
            BigDecimal contract, BigDecimal changes, BigDecimal materialsBuild, BigDecimal materialsFinish,
            BigDecimal total, BigDecimal settled, BigDecimal remaining) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PaymentAmounts(
            BigDecimal contract, BigDecimal changes, BigDecimal build, BigDecimal finish, BigDecimal total) {
    }

    /**
     * A payment row. {@code paid} is kept as a loose value (a flag or an amount, whatever the
     * sheet holds); the writer interprets it.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Payment(
            String label, PaymentAmounts amounts, Object paid, LocalDate issueDate,
            BigDecimal planPct, String comment, Integer row,
            List<String> notes, String kind, String currency, Boolean nonProject) {

        /** The parser fields of the first contract (no notes, kind, currency or non-project flag). */
        public Payment(String label, PaymentAmounts amounts, Object paid, LocalDate issueDate,
                       BigDecimal planPct, String comment, Integer row) {
            this(label, amounts, paid, issueDate, planPct, comment, row, null, null, null, null);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RozliczenieData(
            RozliczenieSummary summary,
            @JsonProperty(value = "payments", required = true) List<Payment> payments) implements ParseData {
        public RozliczenieData {
            payments = mandatory(payments, "payments");
        }
    }

    // ------------------------------------------------------------------ DOSTAW

    /** A delivery row. Dates and terms are free text in the sheet and stay strings. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record DeliveryRow(
            String orderRef, String orderDate, String deliveryTerm, String status, String category,
            String location, String product, String productRu, String model,
            String qtyRaw, BigDecimal qty, String qtyNote,
            BigDecimal grossPrice23, BigDecimal netPrice, BigDecimal grossPrice8, BigDecimal value,
            String shop, String link, String comment, String proFormaStatus, Integer row) {
    }

    /** {@code layout} is {@code A} or {@code B}. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record DostawData(
            String layout,
            @JsonProperty(value = "rows", required = true) List<DeliveryRow> rows,
            List<PlannedMaterialRow> plannedMaterials) implements ParseData {
        public DostawData {
            rows = mandatory(rows, "rows");
            plannedMaterials = plannedMaterials == null ? List.of() : List.copyOf(plannedMaterials);
        }

        /** A sheet without the planned-materials block. */
        public DostawData(String layout, List<DeliveryRow> rows) {
            this(layout, rows, List.of());
        }
    }

    /**
     * A planned material at the earliest stage (no product chosen yet) from the bottom block of the
     * delivery sheet: a room and a material type, plus quantity, unit, comment and link when present.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PlannedMaterialRow(
            String room, String materialType, String category,
            BigDecimal quantity, String unit, String comment, String link, Integer row) {
    }
}
