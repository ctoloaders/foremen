package com.foremen.service.estimate;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * FOR-05-15 / FOR-05-16 water-fill: spreads a project-wide total over rooms, smallest need first, each
 * room capped at its own need, the leftover discarded. Shared by the finishing materials merge and the
 * package works distribution.
 */
public final class WaterFill {

    private WaterFill() {
    }

    /** One candidate of the fill: its key (room id) and its need. */
    public record Need<K extends Comparable<K>>(K key, BigDecimal need) {
    }

    /**
     * Allocates {@code total} over the needs in ascending order of need (tie-break by key). Only keys
     * with an allocation above zero are returned, in fill order. Needs that are null or not positive
     * are skipped. A null or non-positive total gives an empty result.
     */
    public static <K extends Comparable<K>> Map<K, BigDecimal> allocate(List<Need<K>> needs, BigDecimal total) {
        Map<K, BigDecimal> result = new LinkedHashMap<>();
        BigDecimal remaining = total != null ? total : BigDecimal.ZERO;
        if (needs == null || remaining.signum() <= 0) {
            return result;
        }
        List<Need<K>> sorted = new ArrayList<>();
        for (Need<K> n : needs) {
            if (n != null && n.need() != null && n.need().signum() > 0) {
                sorted.add(n);
            }
        }
        sorted.sort(Comparator.<Need<K>, BigDecimal>comparing(Need::need).thenComparing(Need::key));
        for (Need<K> n : sorted) {
            BigDecimal alloc = remaining.min(n.need());
            remaining = remaining.subtract(alloc);
            result.put(n.key(), alloc);
            if (remaining.signum() <= 0) {
                break;
            }
        }
        return result;
    }
}
