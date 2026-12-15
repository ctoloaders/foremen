package com.foremen.service.gdriveimport.report;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * FOR-05-04b (Requirement 14.1, 14.3) - the part of the report one section process stores: the parse
 * methods, validators, checkpoints and the code lists with sheet and row. Immutable; built by
 * {@link ImportReportBuilder}. {@link #toMap()} gives the JSON shape stored in
 * {@code gdrive_import_sections.part}:
 * {@code {parseMethods: [..], validators: [..], checkpoints: [..], lists: {code: [{sheet,row,params}]},
 * listTotals: {code: n}}} ({@code listTotals} only for lists cut at the entry cap).
 */
public record ImportReport(
        List<String> parseMethods,
        List<Map<String, Object>> validators,
        List<Map<String, Object>> checkpoints,
        Map<String, List<Map<String, Object>>> lists,
        Map<String, Integer> listTotals,
        Map<String, Object> scriptVersion) {

    /** A report without script version data. */
    public ImportReport(List<String> parseMethods, List<Map<String, Object>> validators,
                        List<Map<String, Object>> checkpoints, Map<String, List<Map<String, Object>>> lists,
                        Map<String, Integer> listTotals) {
        this(parseMethods, validators, checkpoints, lists, listTotals, null);
    }

    /** Script version id of the entry, or {@code null}. */
    public Long scriptVersionId() {
        return longOf("versionId");
    }

    public Integer scriptAttemptsTried() {
        Long n = longOf("attemptsTried");
        return n == null ? null : n.intValue();
    }

    public Long generatedVersionId() {
        return longOf("generatedVersionId");
    }

    private Long longOf(String key) {
        return scriptVersion != null && scriptVersion.get(key) instanceof Number n ? n.longValue() : null;
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("parseMethods", new ArrayList<>(parseMethods));
        m.put("validators", new ArrayList<>(validators));
        m.put("checkpoints", new ArrayList<>(checkpoints));
        m.put("lists", new LinkedHashMap<>(lists));
        if (!listTotals.isEmpty()) {
            m.put("listTotals", new LinkedHashMap<>(listTotals));
        }
        if (scriptVersion != null && !scriptVersion.isEmpty()) {
            m.put("scriptVersion", new LinkedHashMap<>(scriptVersion));
        }
        return m;
    }
}
