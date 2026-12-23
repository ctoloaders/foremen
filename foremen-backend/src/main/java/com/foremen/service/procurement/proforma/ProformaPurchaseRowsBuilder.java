package com.foremen.service.procurement.proforma;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

import com.foremen.service.procurement.planner.PositionMoneyMath;

/**
 * FOR-06-14 (R2.2, R2.3, R2.5, R2.8, R3.4, R3.7, R3.13): builds the rows of a Materials_Draft from its state
 * (sources, mode, VAT, Markup, price overrides). Pure; the frontend helper {@code purchaseRows} mirrors it and
 * both are checked against the same vectors.
 *
 * <p>Prices are gross. Default gross of a row = {@code round2(purchase gross × (1 + markup / 100))}; an override
 * replaces it and is not touched by a Markup change. Net = {@code round2(gross / (1 + vat / 100))}, VAT =
 * gross − net, so the gross shown is the gross stored. Totals are sums of the rounded rows.
 */
public final class ProformaPurchaseRowsBuilder {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final int SCALE = 2;
    private static final RoundingMode ROUNDING = RoundingMode.HALF_UP;

    private ProformaPurchaseRowsBuilder() {
    }

    /** One source Purchase_Line. {@code clientGrossOverride} is the edited Line_Mode price, or {@code null}. */
    public record Source(Long procurementLineId, LocalDate purchaseDay, String description, BigDecimal quantity,
                         String unitName, BigDecimal purchaseGross, BigDecimal clientGrossOverride) {
    }

    /** The draft state. {@code dayOverrides} is keyed by purchase day (Day_Mode edited prices). */
    public record Input(ProformaPurchaseMode mode, BigDecimal markupPercent, BigDecimal vatRatePercent,
                        List<Source> sources, Map<LocalDate, BigDecimal> dayOverrides) {
    }

    /**
     * One proforma row. {@code sourceLineIds} are the source lines it links to (one in Line_Mode, all of the day
     * in Day_Mode). {@code description} is {@code null} for a day row: the caller localizes "Purchase of day".
     */
    public record Row(ProformaLineKind kind, LocalDate purchaseDay, String description, BigDecimal quantity,
                      String unitName, BigDecimal purchaseGross, BigDecimal unitSaleNet, BigDecimal net,
                      BigDecimal vat, BigDecimal gross, boolean edited, List<Long> sourceLineIds) {
    }

    /** {@code rows} in display order; {@code totals} are sums of the rounded rows. */
    public record Result(List<Row> rows, PositionMoneyMath.Totals totals) {
    }

    public static Result build(Input input) {
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(input.mode(), "mode");
        Objects.requireNonNull(input.vatRatePercent(), "vatRatePercent");
        BigDecimal markup = input.markupPercent() == null ? BigDecimal.ZERO : input.markupPercent();
        if (markup.signum() < 0) {
            throw new IllegalArgumentException("markupPercent must be >= 0");
        }
        BigDecimal factor = BigDecimal.ONE.add(markup.divide(HUNDRED));
        List<Source> sources = input.sources() == null ? List.of() : input.sources();

        List<Row> rows = new ArrayList<>();
        if (input.mode() == ProformaPurchaseMode.LINE) {
            for (Source s : sources) {
                boolean edited = s.clientGrossOverride() != null;
                BigDecimal gross = edited ? s.clientGrossOverride() : markedUp(s.purchaseGross(), factor);
                rows.add(row(ProformaLineKind.PURCHASE, s.purchaseDay(), s.description(), s.quantity(),
                        s.unitName(), s.purchaseGross(), gross, edited, input.vatRatePercent(),
                        List.of(s.procurementLineId())));
            }
        } else {
            Map<LocalDate, List<Source>> byDay = new TreeMap<>();
            for (Source s : sources) {
                byDay.computeIfAbsent(s.purchaseDay(), d -> new ArrayList<>()).add(s);
            }
            Map<LocalDate, BigDecimal> overrides = input.dayOverrides() == null ? Map.of() : input.dayOverrides();
            for (Map.Entry<LocalDate, List<Source>> e : byDay.entrySet()) {
                BigDecimal sum = BigDecimal.ZERO;
                List<Long> ids = new ArrayList<>();
                for (Source s : e.getValue()) {
                    sum = sum.add(s.purchaseGross());
                    ids.add(s.procurementLineId());
                }
                BigDecimal override = overrides.get(e.getKey());
                boolean edited = override != null;
                BigDecimal gross = edited ? override : markedUp(sum, factor);
                rows.add(row(ProformaLineKind.PURCHASE_DAY, e.getKey(), null,
                        BigDecimal.valueOf(e.getValue().size()), null, sum, gross, edited,
                        input.vatRatePercent(), List.copyOf(ids)));
            }
        }
        List<PositionMoneyMath.Line> lines = new ArrayList<>();
        for (Row r : rows) {
            lines.add(new PositionMoneyMath.Line(r.net(), r.vat(), r.gross()));
        }
        return new Result(List.copyOf(rows), PositionMoneyMath.sum(lines));
    }

    private static BigDecimal markedUp(BigDecimal purchaseGross, BigDecimal factor) {
        return round2(purchaseGross.multiply(factor));
    }

    private static Row row(ProformaLineKind kind, LocalDate day, String description, BigDecimal quantity,
                           String unitName, BigDecimal purchaseGross, BigDecimal gross, boolean edited,
                           BigDecimal vatRatePercent, List<Long> ids) {
        BigDecimal g = round2(gross);
        BigDecimal net = round2(g.multiply(HUNDRED).divide(HUNDRED.add(vatRatePercent), 10, ROUNDING));
        BigDecimal vat = g.subtract(net);
        BigDecimal unitNet = quantity != null && quantity.signum() > 0
                ? net.divide(quantity, SCALE, ROUNDING) : net;
        return new Row(kind, day, description, quantity, unitName, round2(purchaseGross), unitNet, net, vat, g,
                edited, ids);
    }

    private static BigDecimal round2(BigDecimal v) {
        return v.setScale(SCALE, ROUNDING);
    }
}
