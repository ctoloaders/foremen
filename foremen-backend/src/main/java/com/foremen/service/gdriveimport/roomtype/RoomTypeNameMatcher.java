package com.foremen.service.gdriveimport.roomtype;

import com.foremen.service.gdriveimport.writer.WorkMatcher;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * Pure rule-based room-type matcher (Requirement 21.5). Scores a name against the normalized {@code nameRu},
 * {@code namePl} and {@code code} of every catalogue entry: similarity is {@code 1 - Levenshtein / max length}, and a
 * whole-token containment counts at least 0.8. The best entry is accepted when its score is at least
 * {@value #MIN_SCORE}, it is unique, and it beats the second best entry by at least {@value #MIN_MARGIN}.
 */
public final class RoomTypeNameMatcher {

    public static final double MIN_SCORE = 0.8;
    public static final double MIN_MARGIN = 0.15;
    private static final double CONTAINMENT_SCORE = 0.8;
    private static final double EPS = 1e-9;

    private RoomTypeNameMatcher() {}

    public static Optional<CatalogueEntry> match(String name, Collection<CatalogueEntry> catalogue) {
        String query = WorkMatcher.normalizeName(name);
        if (query.isEmpty() || catalogue == null || catalogue.isEmpty()) {
            return Optional.empty();
        }
        CatalogueEntry best = null;
        double bestScore = -1;
        double second = 0;
        for (CatalogueEntry e : catalogue) {
            if (e == null) {
                continue;
            }
            double s = score(query, e);
            if (s > bestScore) {
                second = Math.max(bestScore, 0);
                bestScore = s;
                best = e;
            } else if (s > second) {
                second = s;
            }
        }
        if (best == null || bestScore + EPS < MIN_SCORE || bestScore - second + EPS < MIN_MARGIN) {
            return Optional.empty();
        }
        return Optional.of(best);
    }

    static double score(String query, CatalogueEntry e) {
        double best = 0;
        for (String raw : new String[] {e.nameRu(), e.namePl(), e.code()}) {
            String n = WorkMatcher.normalizeName(raw);
            if (n.isEmpty()) {
                continue;
            }
            double s = similarity(query, n);
            if (containsTokens(query, n) || containsTokens(n, query)) {
                s = Math.max(s, CONTAINMENT_SCORE);
            }
            best = Math.max(best, s);
        }
        return best;
    }

    /** True when {@code inner}'s tokens appear as a contiguous run of whole tokens in {@code outer}. */
    private static boolean containsTokens(String outer, String inner) {
        List<String> o = Arrays.asList(outer.split(" "));
        List<String> i = Arrays.asList(inner.split(" "));
        return i.size() <= o.size() && Collections.indexOfSubList(o, i) >= 0;
    }

    private static double similarity(String a, String b) {
        int max = Math.max(a.length(), b.length());
        return max == 0 ? 1 : 1.0 - (double) levenshtein(a, b) / max;
    }

    private static int levenshtein(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[b.length()];
    }
}
