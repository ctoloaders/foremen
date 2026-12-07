package com.foremen.service.procurement.planner;

import com.foremen.service.procurement.externalorder.DeliveryAllocation;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Splits a delivery cost across positions proportionally to their weights using the largest-remainder
 * method on cents (FOR-11-01, Requirement 4.3). The shares always sum exactly to the total.
 */
public final class DeliveryCostAllocator {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private DeliveryCostAllocator() {
    }

    /**
     * @param total   amount to split (rounded to cents HALF_UP first)
     * @param weights weight per position (typically the purchase line net); {@code null} and negative
     *                values count as zero
     * @return shares at scale 2, same order and size as {@code weights}; empty for an empty list
     */
    public static List<BigDecimal> allocate(BigDecimal total, List<BigDecimal> weights) {
        return allocateProportional(total, weights);
    }

    /**
     * FOR-11-07b (R21.5): split honouring the order's mode and the per-line exclusion flags.
     * Excluded lines get zero and stay out of the PROPORTIONAL base. EQUAL gives every eligible line
     * {@code floor(total / eligible)} cents; the leftover cents go one each to the last eligible lines, so
     * shares differ by at most one cent and the last line absorbs the remainder. No eligible line: all zero.
     *
     * @param mode     {@code null} counts as PROPORTIONAL
     * @param excluded flag per line; {@code null} or a short list counts as "not excluded"
     */
    public static List<BigDecimal> allocate(BigDecimal total, List<BigDecimal> weights, DeliveryAllocation mode,
                                            List<Boolean> excluded) {
        if (weights == null || weights.isEmpty()) {
            return new ArrayList<>();
        }
        int n = weights.size();
        List<Integer> eligible = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            if (excluded == null || i >= excluded.size() || !Boolean.TRUE.equals(excluded.get(i))) {
                eligible.add(i);
            }
        }
        BigDecimal zero = BigDecimal.valueOf(0, 2);
        List<BigDecimal> result = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            result.add(zero);
        }
        if (eligible.isEmpty()) {
            return result;
        }
        List<BigDecimal> shares;
        if (mode == DeliveryAllocation.EQUAL) {
            shares = equal(total, eligible.size());
        } else {
            List<BigDecimal> w = new ArrayList<>(eligible.size());
            for (int idx : eligible) {
                w.add(weights.get(idx));
            }
            shares = allocateProportional(total, w);
        }
        for (int k = 0; k < eligible.size(); k++) {
            result.set(eligible.get(k), shares.get(k));
        }
        return result;
    }

    private static List<BigDecimal> equal(BigDecimal total, int k) {
        long totalCents = total == null ? 0L
                : total.multiply(HUNDRED).setScale(0, RoundingMode.HALF_UP).longValueExact();
        boolean negative = totalCents < 0;
        long cents = Math.abs(totalCents);
        long base = cents / k;
        long rest = cents % k;
        List<BigDecimal> shares = new ArrayList<>(k);
        for (int i = 0; i < k; i++) {
            long share = base + (i >= k - rest ? 1 : 0);
            shares.add(BigDecimal.valueOf(negative ? -share : share, 2));
        }
        return shares;
    }

    private static List<BigDecimal> allocateProportional(BigDecimal total, List<BigDecimal> weights) {
        if (weights == null || weights.isEmpty()) {
            return new ArrayList<>();
        }
        int n = weights.size();
        long totalCents = total == null ? 0L
                : total.multiply(HUNDRED).setScale(0, RoundingMode.HALF_UP).longValueExact();
        boolean negative = totalCents < 0;
        long cents = Math.abs(totalCents);

        List<BigDecimal> w = new ArrayList<>(n);
        BigDecimal sumW = BigDecimal.ZERO;
        for (BigDecimal weight : weights) {
            BigDecimal v = weight == null || weight.signum() < 0 ? BigDecimal.ZERO : weight;
            w.add(v);
            sumW = sumW.add(v);
        }

        long[] shares = new long[n];
        if (sumW.signum() == 0) {
            long base = cents / n;
            long rest = cents % n;
            for (int i = 0; i < n; i++) {
                shares[i] = base + (i < rest ? 1 : 0);
            }
        } else {
            BigDecimal[] remainders = new BigDecimal[n];
            BigDecimal centsBd = BigDecimal.valueOf(cents);
            long assigned = 0;
            for (int i = 0; i < n; i++) {
                BigDecimal numerator = centsBd.multiply(w.get(i));
                BigDecimal floor = numerator.divideToIntegralValue(sumW);
                remainders[i] = numerator.subtract(floor.multiply(sumW));
                shares[i] = floor.longValueExact();
                assigned += shares[i];
            }
            long left = cents - assigned;
            List<Integer> order = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                order.add(i);
            }
            order.sort(Comparator.<Integer, BigDecimal>comparing(i -> remainders[i]).reversed()
                    .thenComparingInt(i -> i));
            for (int k = 0; k < left; k++) {
                shares[order.get(k)]++;
            }
        }

        List<BigDecimal> result = new ArrayList<>(n);
        for (long share : shares) {
            result.add(BigDecimal.valueOf(negative ? -share : share, 2));
        }
        return result;
    }
}
