package com.foremen.service.gdriveimport.parse;

import java.util.List;

/**
 * FOR-05-04b (design B3) - a parsed envelope. {@code data} is {@code null} when {@code ok=false}
 * (the script could not find the mandatory anchors); {@code diagnostics} is then the whole answer.
 */
public record ParseResult(
        ParseGroup group,
        int version,
        boolean ok,
        ParseModel.ParseData data,
        List<ParseModel.Diagnostic> diagnostics) {

    public ParseResult {
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
    }

    /** The data record as the given type; fails when the group produced another record type. */
    public <T extends ParseModel.ParseData> T dataAs(Class<T> type) {
        if (data == null) {
            throw new IllegalStateException("Parse result of " + group + " has no data (ok=false)");
        }
        return type.cast(data);
    }
}
