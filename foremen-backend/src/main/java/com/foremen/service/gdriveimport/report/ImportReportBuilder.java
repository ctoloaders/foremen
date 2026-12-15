package com.foremen.service.gdriveimport.report;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * FOR-05-04b (Requirements 14.1, 14.3) - collects the validators, checkpoints and list entries of one
 * section. Text values are cut at {@code maxTextLength} (no long cell text in the report); a list keeps at
 * most {@code maxEntriesPerList} entries and records the real count in {@code listTotals}. Not thread-safe:
 * one builder per section task.
 */
public class ImportReportBuilder {

    /** Longest text kept for a sheet name or a param value. */
    public static final int DEFAULT_MAX_TEXT = 200;
    public static final int DEFAULT_MAX_ENTRIES = 500;

    private final int maxTextLength;
    private final int maxEntriesPerList;
    private final Set<String> parseMethods = new LinkedHashSet<>();
    private final List<Map<String, Object>> validators = new ArrayList<>();
    private final List<Map<String, Object>> checkpoints = new ArrayList<>();
    private final Map<String, List<Map<String, Object>>> lists = new LinkedHashMap<>();
    private final Map<String, Integer> totals = new LinkedHashMap<>();
    private Map<String, Object> scriptVersion;

    public ImportReportBuilder() {
        this(DEFAULT_MAX_TEXT, DEFAULT_MAX_ENTRIES);
    }

    public ImportReportBuilder(int maxTextLength, int maxEntriesPerList) {
        this.maxTextLength = Math.max(1, maxTextLength);
        this.maxEntriesPerList = Math.max(1, maxEntriesPerList);
    }

    public ImportReportBuilder parseMethod(String method) {
        if (method != null && !method.isBlank()) {
            parseMethods.add(method);
        }
        return this;
    }

    /**
     * FOR-05-04c (Requirement 8): the script version that produced the parse of {@code section} (a group or
     * section code), how many versions were tried and whether a version was generated during the run
     * ({@code generationOutcome} {@code ACTIVATED} or {@code FAILED}). {@code versionId} is {@code null}
     * when no version passed. Stored next to the validators in the section part.
     */
    public ImportReportBuilder scriptVersion(String section, Long versionId, Integer versionNo,
                                             Integer attemptsTried, Long generatedVersionId,
                                             String generationOutcome) {
        return scriptVersion(section, versionId, versionNo, attemptsTried, generatedVersionId, null,
                generationOutcome);
    }

    /** As above, also with the number of the generated version, which the report shows. */
    public ImportReportBuilder scriptVersion(String section, Long versionId, Integer versionNo,
                                             Integer attemptsTried, Long generatedVersionId,
                                             Integer generatedVersionNo, String generationOutcome) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("group", cut(section));
        if (versionId != null) {
            m.put("versionId", versionId);
        }
        if (versionNo != null) {
            m.put("versionNo", versionNo);
        }
        if (attemptsTried != null) {
            m.put("attemptsTried", attemptsTried);
        }
        if (generatedVersionId != null) {
            m.put("generatedVersionId", generatedVersionId);
            if (generatedVersionNo != null) {
                m.put("generatedVersionNo", generatedVersionNo);
            }
            if (generationOutcome != null) {
                m.put("generationOutcome", cut(generationOutcome));
            }
        }
        this.scriptVersion = m;
        return this;
    }

    /** One list entry: {@code code} must be a {@link ReportCodes} code; {@code row} is 1-based. */
    public ImportReportBuilder entry(String code, String sheet, int row, Map<String, ?> params) {
        if (!ReportCodes.isKnown(code)) {
            throw new IllegalArgumentException("Unknown report code: " + code);
        }
        totals.merge(code, 1, Integer::sum);
        List<Map<String, Object>> list = lists.computeIfAbsent(code, k -> new ArrayList<>());
        if (list.size() < maxEntriesPerList) {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("sheet", cut(sheet));
            e.put("row", row);
            Map<String, Object> p = sanitize(params);
            if (!p.isEmpty()) {
                e.put("params", p);
            }
            list.add(e);
        }
        return this;
    }

    public ImportReportBuilder entry(String code, String sheet, int row) {
        return entry(code, sheet, row, null);
    }

    /** A validator result ({@code PASS}, {@code WARN} or {@code FAIL}) with the compared figures. */
    public ImportReportBuilder validator(String code, String result, BigDecimal expected, BigDecimal actual,
                                         Map<String, ?> params) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("code", code);
        v.put("result", result);
        if (expected != null) {
            v.put("expected", expected);
        }
        if (actual != null) {
            v.put("actual", actual);
        }
        if (expected != null && actual != null) {
            v.put("difference", actual.subtract(expected));
        }
        Map<String, Object> p = sanitize(params);
        if (!p.isEmpty()) {
            v.put("params", p);
        }
        validators.add(v);
        return this;
    }

    /** A checkpoint: {@code result} is {@code PASSED}, {@code WARNED}, {@code FAILED} or {@code SKIPPED}. */
    public ImportReportBuilder checkpoint(String code, String section, String result, int passed, int total,
                                          Map<String, ?> params) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("code", code);
        c.put("section", section);
        c.put("result", result);
        c.put("passed", passed);
        c.put("total", total);
        Map<String, Object> p = sanitize(params);
        if (!p.isEmpty()) {
            c.put("params", p);
        }
        checkpoints.add(c);
        return this;
    }

    public ImportReport build() {
        Map<String, List<Map<String, Object>>> copy = new LinkedHashMap<>();
        lists.forEach((k, v) -> copy.put(k, List.copyOf(v)));
        Map<String, Integer> cut = new LinkedHashMap<>();
        lists.forEach((k, v) -> {
            int total = totals.getOrDefault(k, v.size());
            if (total > v.size()) {
                cut.put(k, total);
            }
        });
        return new ImportReport(List.copyOf(parseMethods), List.copyOf(validators), List.copyOf(checkpoints),
                copy, cut, scriptVersion == null ? null : new LinkedHashMap<>(scriptVersion));
    }

    private Map<String, Object> sanitize(Map<String, ?> params) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (params == null) {
            return out;
        }
        params.forEach((k, v) -> {
            if (k == null || v == null) {
                return;
            }
            if (v instanceof Number || v instanceof Boolean) {
                out.put(k, v);
            } else {
                out.put(k, cut(v.toString()));
            }
        });
        return out;
    }

    private String cut(String s) {
        if (s == null) {
            return null;
        }
        return s.length() <= maxTextLength ? s : s.substring(0, maxTextLength);
    }
}
