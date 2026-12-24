package com.foremen.service.document.check;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * FOR-05-08 Round 11 item 6: pure text comparison for the first, model-free step of a content check.
 * Coverage is the share of the words of the previous version that also appear in the uploaded file
 * (as a multiset). A signed copy adds signatures and stamps but removes nothing, so a faithful copy
 * scores close to 1.
 */
public final class TextCoverage {

    private TextCoverage() {
    }

    /** Words of {@code previous} found in {@code upload}; {@code 1.0} when {@code previous} has no words. */
    public static double coverage(String previous, String upload) {
        Map<String, Integer> pool = words(upload);
        int total = 0;
        int matched = 0;
        for (Map.Entry<String, Integer> word : words(previous).entrySet()) {
            total += word.getValue();
            int available = pool.getOrDefault(word.getKey(), 0);
            matched += Math.min(available, word.getValue());
        }
        return total == 0 ? 1.0 : (double) matched / total;
    }

    /** Number of words in a text. */
    public static int wordCount(String text) {
        return words(text).values().stream().mapToInt(Integer::intValue).sum();
    }

    static Map<String, Integer> words(String text) {
        Map<String, Integer> out = new HashMap<>();
        if (text == null) {
            return out;
        }
        for (String word : text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (!word.isEmpty()) {
                out.merge(word, 1, Integer::sum);
            }
        }
        return out;
    }
}
