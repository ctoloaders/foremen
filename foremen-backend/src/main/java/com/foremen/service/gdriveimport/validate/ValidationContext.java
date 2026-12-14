package com.foremen.service.gdriveimport.validate;

import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel;
import com.foremen.service.gdriveimport.parse.ParseResult;

import java.util.Map;
import java.util.Optional;

/** FOR-05-04b - the parse results available to a validator and the tolerances. */
public record ValidationContext(Map<ParseGroup, ParseResult> results, Tolerances tolerances) {

    public ValidationContext {
        results = Map.copyOf(results);
    }

    /** The data of a group, empty when the group was not parsed or its result is not ok. */
    public <T extends ParseModel.ParseData> Optional<T> data(ParseGroup group, Class<T> type) {
        ParseResult result = results.get(group);
        if (result == null || !result.ok() || result.data() == null) {
            return Optional.empty();
        }
        return Optional.of(result.dataAs(type));
    }
}
