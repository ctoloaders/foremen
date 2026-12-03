package com.foremen.dao.model;

import java.util.List;

/**
 * The last analog search of one purchase position (FOR-11-02 bug-report Round 4): the query and
 * the hits of the last page the search returned. Stored in {@code purchase_positions.analog_search_last}
 * as JSON, so reopening the search shows the previous results without calling the agent again.
 */
public record AnalogSearchSnapshot(String query, String searchedAt, List<Hit> hits) {

    /** One product page found by the search. */
    public record Hit(String title, String url, String snippet, String imageUrl, String manufacturer,
                      String price, String seller) {
    }
}
