package com.foremen.service.gdriveimport.writer;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.foremen.service.gdriveimport.parse.ParseModel.OfertaLine;

/**
 * FOR-05-04c task 23.1 (Requirement 29.2c, design I2) - an approximate name index over catalogue works. The
 * similarity of two names is {@code 1 - Levenshtein / max length} over the normalized names with their tokens
 * sorted, so a different word order does not lower it. Candidates are distinct works: several names of one work
 * (the {@code Oferta} name and the catalogue name) count once, with the best similarity.
 */
final class NameIndex {

    /** A name that points to a catalogue work; {@code oferta} is the {@code Oferta} row when the name came from one. */
    record Candidate(String name, Long workItemId, OfertaLine oferta) {
    }

    /** The outcome of a lookup: the best candidate, its similarity, and whether a second one is too close. */
    record Result(Candidate best, double similarity, boolean ambiguous) {
        static final Result NONE = new Result(null, 0d, false);
    }

    private final List<Candidate> candidates;

    NameIndex(Collection<Candidate> candidates) {
        this.candidates = candidates == null ? List.of() : candidates.stream()
                .filter(c -> c != null && c.workItemId() != null && !WorkMatcher.normalizeName(c.name()).isEmpty())
                .toList();
    }

    /**
     * The unique best candidate whose similarity is at least {@code minSimilarity}. WHEN another work scores within
     * {@code margin} of the best, the result is {@code ambiguous} and carries no usable best (best is still
     * returned for reporting). Returns {@link Result#NONE} when nothing reaches the threshold.
     */
    Result uniqueBest(String name, double minSimilarity, double margin) {
        if (sortedTokens(name).isEmpty()) {
            return Result.NONE;
        }
        Map<Long, Scored> bestPerWork = new HashMap<>();
        for (Candidate c : candidates) {
            double s = similarity(name, c.name());
            Scored prev = bestPerWork.get(c.workItemId());
            if (prev == null || s > prev.similarity() || (s == prev.similarity() && tieBreak(c, prev.candidate()))) {
                bestPerWork.put(c.workItemId(), new Scored(c, s));
            }
        }
        Scored best = null;
        Scored second = null;
        for (Scored s : bestPerWork.values()) {
            if (best == null || better(s, best)) {
                second = best;
                best = s;
            } else if (second == null || better(s, second)) {
                second = s;
            }
        }
        if (best == null || best.similarity() < minSimilarity) {
            return Result.NONE;
        }
        boolean ambiguous = second != null && best.similarity() - second.similarity() < margin;
        return new Result(best.candidate(), best.similarity(), ambiguous);
    }

    /** Similarity of two names after normalization and token sorting, in {@code [0, 1]}. */
    static double similarity(String a, String b) {
        String x = sortedTokens(a);
        String y = sortedTokens(b);
        return similaritySorted(x, y);
    }

    private static double similaritySorted(String x, String y) {
        if (x.isEmpty() || y.isEmpty()) {
            return 0d;
        }
        int max = Math.max(x.length(), y.length());
        return 1d - (double) levenshtein(x, y) / max;
    }

    private static String sortedTokens(String name) {
        String n = WorkMatcher.normalizeName(name);
        if (n.isEmpty()) {
            return "";
        }
        String[] tokens = n.split(" ");
        Arrays.sort(tokens);
        return String.join(" ", tokens);
    }

    static int levenshtein(String a, String b) {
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

    private record Scored(Candidate candidate, double similarity) {
    }

    /** Higher similarity first; equal similarity by the lower work id, so the result is deterministic. */
    private static boolean better(Scored a, Scored b) {
        if (a.similarity() != b.similarity()) {
            return a.similarity() > b.similarity();
        }
        return a.candidate().workItemId() < b.candidate().workItemId();
    }

    /** Between two names of one work with equal similarity: prefer the one with an {@code Oferta} row. */
    private static boolean tieBreak(Candidate a, Candidate b) {
        return a.oferta() != null && b.oferta() == null;
    }
}
