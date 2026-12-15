package com.foremen.service.gdriveimport.review;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.foremen.service.gdriveimport.GdriveImportSectionCode;

/**
 * FOR-05-04b (Requirement 22.5) - one numbered problem of the review: identical raw problems of a section
 * grouped, with the list of rows, the summed impact and the suggested action code.
 *
 * @param amount impact in the project currency, or {@code null} when the problem has no money figure
 * @param items  impact as an item count, or {@code null}
 */
public record Problem(int no, Severity severity, GdriveImportSectionCode section, String code,
                      Map<String, Object> params, BigDecimal amount, Integer items, List<RowRef> rows,
                      String actionCode) {

    /** {@code ERROR} sorts before {@code WARNING}. */
    public enum Severity {
        ERROR, WARNING,
        /** FOR-05-04c: informational only; never counts towards the verdict. */
        INFO
    }

    /** A sheet and 1-based row of a problem. */
    public record RowRef(String sheet, int row) {
    }

    /** JSON shape of {@code GdriveImportProblemDto}. */
    public Map<String, Object> toMap(String currency) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("no", no);
        m.put("severity", severity.name());
        m.put("section", section.name());
        m.put("code", code);
        if (!params.isEmpty()) {
            m.put("params", new LinkedHashMap<>(params));
        }
        Map<String, Object> impact = new LinkedHashMap<>();
        if (amount != null) {
            impact.put("amount", amount);
            impact.put("currency", currency);
        }
        if (items != null) {
            impact.put("items", items);
        }
        m.put("impact", impact);
        List<Map<String, Object>> rowMaps = new ArrayList<>();
        for (RowRef r : rows) {
            Map<String, Object> rm = new LinkedHashMap<>();
            rm.put("sheet", r.sheet());
            rm.put("row", r.row());
            rowMaps.add(rm);
        }
        m.put("rows", rowMaps);
        m.put("actionCode", actionCode);
        return m;
    }
}
