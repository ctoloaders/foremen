package com.foremen.service.gdriveimport.decision;

import com.foremen.service.gdriveimport.parse.ParseModel.DodatkoweData;
import com.foremen.service.gdriveimport.parse.ParseModel.OfertaData;
import com.foremen.service.gdriveimport.parse.ParseModel.OfertaLine;
import com.foremen.service.gdriveimport.parse.ParseModel.Room;
import com.foremen.service.gdriveimport.parse.ParseModel.SumaData;
import com.foremen.service.gdriveimport.parse.ParseModel.WymiaryData;
import com.foremen.service.gdriveimport.validate.OfertaVsSumaTotal;
import com.foremen.service.gdriveimport.validate.Tolerances;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;

/**
 * FOR-05-04c (Requirements 24.3, 24.4, 24.14; design G3) - pure builders of the candidates of an
 * {@code ESTIMATE_TOTAL} and a {@code FLOOR_AREA} decision. Every value is computed from parsed figures only;
 * nothing is read from the database and nothing is matched against the catalogue.
 *
 * <p>Sources whose values differ by no more than the base tolerance of their unit are merged into one
 * candidate that carries all their codes. The "equal within tolerance" relation is closed transitively, so the
 * remaining candidates are pairwise farther apart than the tolerance.
 */
public final class DecisionCandidates {

    public static final String ESTIMATE_TOTAL = "ESTIMATE_TOTAL";
    public static final String FLOOR_AREA = "FLOOR_AREA";

    public static final String UNIT_MONEY = "MONEY";
    public static final String UNIT_AREA = "AREA";

    public static final String SUMA_NET_LESS_ANNEXES = "SUMA_NET_LESS_ANNEXES";
    public static final String OFERTA_DECLARED_TOTAL = "OFERTA_DECLARED_TOTAL";
    public static final String OFERTA_LINES_SUM = "OFERTA_LINES_SUM";
    public static final String OFERTA_PRICED_SUM = "OFERTA_PRICED_SUM";
    public static final String WYMIARY_SHEET_TOTAL = "WYMIARY_SHEET_TOTAL";
    public static final String WYMIARY_ROOMS_SUM = "WYMIARY_ROOMS_SUM";

    /** Row of the contract total on the {@code Oferta} sheet (Requirement 24.3). */
    static final int OFERTA_TOTAL_ROW = 3;

    private DecisionCandidates() {
    }

    /**
     * One candidate figure. {@code codes} lists every source code merged into it ({@code code} is the first);
     * {@code row} is the 1-based source row, or null when the figure is a sum over many rows.
     */
    public record Candidate(String code, List<String> codes, BigDecimal value, String sheet, Integer row) {
        public Candidate {
            codes = List.copyOf(codes);
        }

        /** True when {@code choice} is this candidate's code or one of the codes merged into it. */
        public boolean hasCode(String choice) {
            return codes.contains(choice);
        }

        /** The JSON form stored in {@code gdrive_import_decisions.candidates}. */
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", code);
            m.put("codes", codes);
            m.put("value", value);
            m.put("sheet", sheet);
            m.put("row", row);
            return m;
        }
    }

    /** Candidates plus the recommended one (one of them). */
    public record Result(List<Candidate> candidates, Candidate recommended) {
        public Result {
            candidates = List.copyOf(candidates);
        }

        public String recommendedCode() {
            return recommended.code();
        }
    }

    /** The money-total candidates of Requirement 24.3 with the recommendation of Requirement 24.4. */
    public static Result buildEstimateTotal(OfertaData oferta, SumaData suma, DodatkoweData dodatkowe,
                                            Tolerances tolerances) {
        List<Candidate> sources = new ArrayList<>();
        if (suma != null && suma.netto() != null) {
            BigDecimal annexes = dodatkowe == null ? BigDecimal.ZERO : OfertaVsSumaTotal.activeAnnexSum(dodatkowe);
            sources.add(source(SUMA_NET_LESS_ANNEXES, suma.netto().subtract(annexes), "Suma", null));
        }
        if (oferta != null) {
            if (oferta.contractTotal() != null) {
                sources.add(source(OFERTA_DECLARED_TOTAL, oferta.contractTotal(), "Oferta", OFERTA_TOTAL_ROW));
            }
            BigDecimal linesSum = BigDecimal.ZERO;
            BigDecimal priced = BigDecimal.ZERO;
            for (OfertaLine l : oferta.lines()) {
                if (l.value() != null) {
                    linesSum = linesSum.add(l.value());
                }
                if (l.qty() != null && l.qty().signum() > 0 && l.price() != null) {
                    priced = priced.add(l.qty().multiply(l.price()));
                }
            }
            sources.add(source(OFERTA_LINES_SUM, linesSum, "Oferta", null));
            sources.add(source(OFERTA_PRICED_SUM, priced, "Oferta", null));
        }
        List<Candidate> merged = merge(sources, tolerances::moneyEqual);
        return new Result(merged, recommended(merged));
    }

    /** The floor-area candidates of Requirement 24.14; the recommendation is the rooms' sum. */
    public static Result buildFloorArea(WymiaryData wymiary, Tolerances tolerances) {
        List<Candidate> sources = new ArrayList<>();
        if (wymiary.totals() != null && wymiary.totals().floorArea() != null) {
            sources.add(new Candidate(WYMIARY_SHEET_TOTAL, List.of(WYMIARY_SHEET_TOTAL),
                    wymiary.totals().floorArea(), "Wymiary", null));
        }
        BigDecimal rooms = BigDecimal.ZERO;
        for (Room r : wymiary.rooms()) {
            if (r.metrics() != null && r.metrics().floorArea() != null) {
                rooms = rooms.add(r.metrics().floorArea());
            }
        }
        sources.add(new Candidate(WYMIARY_ROOMS_SUM, List.of(WYMIARY_ROOMS_SUM), rooms, "Wymiary", null));
        List<Candidate> merged = merge(sources, tolerances::quantityEqual);
        Candidate recommended = merged.stream().filter(c -> c.hasCode(WYMIARY_ROOMS_SUM)).findFirst().orElseThrow();
        return new Result(merged, recommended);
    }

    /**
     * The money candidate that the largest number of sources agree on; on a tie the one carrying
     * {@code OFERTA_PRICED_SUM}, else the first in source order.
     */
    public static Candidate recommended(List<Candidate> candidates) {
        Candidate best = null;
        for (Candidate c : candidates) {
            if (best == null || c.codes().size() > best.codes().size()
                    || (c.codes().size() == best.codes().size() && c.hasCode(OFERTA_PRICED_SUM))) {
                best = c;
            }
        }
        return best;
    }

    private static Candidate source(String code, BigDecimal value, String sheet, Integer row) {
        return new Candidate(code, List.of(code), value.setScale(2, RoundingMode.HALF_UP), sheet, row);
    }

    /** Transitive grouping of sources whose values are equal within the tolerance; the first source leads. */
    private static List<Candidate> merge(List<Candidate> sources, BiPredicate<BigDecimal, BigDecimal> equal) {
        int n = sources.size();
        int[] parent = new int[n];
        for (int i = 0; i < n; i++) {
            parent[i] = i;
        }
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                if (equal.test(sources.get(i).value(), sources.get(j).value())) {
                    int a = find(parent, i);
                    int b = find(parent, j);
                    if (a != b) {
                        parent[Math.max(a, b)] = Math.min(a, b);
                    }
                }
            }
        }
        List<Candidate> result = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (find(parent, i) != i) {
                continue;
            }
            List<String> codes = new ArrayList<>();
            for (int j = i; j < n; j++) {
                if (find(parent, j) == i) {
                    codes.add(sources.get(j).code());
                }
            }
            Candidate lead = sources.get(i);
            result.add(new Candidate(lead.code(), codes, lead.value(), lead.sheet(), lead.row()));
        }
        return result;
    }

    private static int find(int[] parent, int i) {
        while (parent[i] != i) {
            i = parent[i];
        }
        return i;
    }
}
