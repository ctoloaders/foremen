package com.foremen.service.gdriveimport.validate;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Locale;
import java.util.function.Function;

/** FOR-05-04b - null-safe arithmetic shared by the validators. */
final class Figures {

    private Figures() {
    }

    static <T> BigDecimal sum(Collection<T> items, Function<T, BigDecimal> getter) {
        BigDecimal total = BigDecimal.ZERO;
        for (T item : items) {
            BigDecimal v = getter.apply(item);
            if (v != null) {
                total = total.add(v);
            }
        }
        return total;
    }

    static BigDecimal orZero(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    /** Lower case, collapsed spaces; key of name lookups. */
    static String norm(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }
}
