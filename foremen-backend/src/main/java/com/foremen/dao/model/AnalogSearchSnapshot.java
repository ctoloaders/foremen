package com.foremen.dao.model;

import java.util.List;

/**
 * The last analog search of one purchase position (FOR-11-02 bug-report Round 4): the query and
 * the hits of the last search. Stored in {@code purchase_positions.analog_search_last} as JSON, so reopening the
 * search shows the previous results without calling the agent again.
 *
 * <p>FOR-11-07b bug-report R2 #15/#16: the search runs in the background; {@code status} is RUNNING, DONE or FAILED,
 * {@code total} the number of links found, {@code done} the links already checked (picture and price). Old rows
 * without these fields read as a finished search.
 */
public record AnalogSearchSnapshot(String query, String searchedAt, List<Hit> hits, String status, Integer total,
                                   Integer done, String jobId) {

    public static final String RUNNING = "RUNNING";
    public static final String DONE = "DONE";
    public static final String FAILED = "FAILED";

    public AnalogSearchSnapshot(String query, String searchedAt, List<Hit> hits) {
        this(query, searchedAt, hits, DONE, hits == null ? 0 : hits.size(), hits == null ? 0 : hits.size(), null);
    }

    /**
     * One product page found by the search. {@code checked} is false while only the link and title are known (the
     * page is opened next for the picture and the price); {@code null} on rows stored before R2.
     */
    public record Hit(String title, String url, String snippet, String imageUrl, String manufacturer,
                      String price, String seller, Boolean checked) {

        public Hit(String title, String url, String snippet, String imageUrl, String manufacturer, String price,
                   String seller) {
            this(title, url, snippet, imageUrl, manufacturer, price, seller, null);
        }
    }
}
