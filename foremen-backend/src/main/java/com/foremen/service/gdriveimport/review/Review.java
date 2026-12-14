package com.foremen.service.gdriveimport.review;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * FOR-05-04b (Requirement 22.1) - the review stored under {@code review} in the job report: the verdict,
 * the score, every checkpoint, the numbered problems and the money checks.
 */
public record Review(String verdict, Score score, List<Checkpoint> checkpoints, List<Problem> problems,
                     List<MoneyCheck> moneyChecks, String currency) {

    /** Verdict codes ({@code GDRIVE_IMPORT_VERDICTS} of the frontend). */
    public static final String SUCCESS = "SUCCESS";
    public static final String SUCCESS_WITH_WARNINGS = "SUCCESS_WITH_WARNINGS";
    public static final String PARTIAL = "PARTIAL";
    public static final String FAILED = "FAILED";
    public static final String CANCELLED = "CANCELLED";

    /** Score of Requirement 22.3: items from the section counters, checkpoints by result. */
    public record Score(int itemsTotal, int itemsSucceeded, int itemsWarned, int itemsSkipped, int itemsFailed,
                        int checkpointsTotal, int checkpointsPassed, int checkpointsWarned,
                        int checkpointsFailed) {
    }

    /** A compared money figure pair (Requirement 22.6). */
    public record MoneyCheck(String code, BigDecimal expected, BigDecimal actual, BigDecimal difference) {
    }

    /** JSON shape of {@code GdriveImportReviewDto}. */
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("verdict", verdict);
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("itemsTotal", score.itemsTotal());
        s.put("itemsSucceeded", score.itemsSucceeded());
        s.put("itemsWarned", score.itemsWarned());
        s.put("itemsSkipped", score.itemsSkipped());
        s.put("itemsFailed", score.itemsFailed());
        s.put("checkpointsTotal", score.checkpointsTotal());
        s.put("checkpointsPassed", score.checkpointsPassed());
        s.put("checkpointsWarned", score.checkpointsWarned());
        s.put("checkpointsFailed", score.checkpointsFailed());
        m.put("score", s);
        List<Map<String, Object>> cps = new ArrayList<>();
        checkpoints.forEach(c -> cps.add(c.toMap()));
        m.put("checkpoints", cps);
        List<Map<String, Object>> ps = new ArrayList<>();
        problems.forEach(p -> ps.add(p.toMap(currency)));
        m.put("problems", ps);
        List<Map<String, Object>> mcs = new ArrayList<>();
        for (MoneyCheck c : moneyChecks) {
            Map<String, Object> cm = new LinkedHashMap<>();
            cm.put("code", c.code());
            cm.put("expected", c.expected());
            cm.put("actual", c.actual());
            cm.put("difference", c.difference());
            mcs.add(cm);
        }
        m.put("moneyChecks", mcs);
        return m;
    }
}
