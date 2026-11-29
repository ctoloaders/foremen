package com.foremen.service.schedule;

import java.math.BigInteger;
import java.util.Comparator;

/** Dot-separated work-item codes: numeric segments compare as integers, a shorter prefix sorts first. */
public final class NaturalCodeComparator implements Comparator<String> {

    public static final NaturalCodeComparator INSTANCE = new NaturalCodeComparator();

    private NaturalCodeComparator() {
    }

    @Override
    public int compare(String left, String right) {
        boolean leftBlank = left == null || left.isBlank();
        if (leftBlank && (right == null || right.isBlank())) {
            return 0;
        }
        if (leftBlank) {
            return 1;
        }
        if (right == null || right.isBlank()) {
            return -1;
        }
        String[] a = left.split("\\.", -1);
        String[] b = right.split("\\.", -1);
        int shared = Math.min(a.length, b.length);
        for (int i = 0; i < shared; i++) {
            int segment = compareSegment(a[i], b[i]);
            if (segment != 0) {
                return segment;
            }
        }
        return Integer.compare(a.length, b.length);
    }

    private static int compareSegment(String left, String right) {
        boolean leftNumber = left.matches("\\d+");
        boolean rightNumber = right.matches("\\d+");
        if (leftNumber && rightNumber) {
            return new BigInteger(left).compareTo(new BigInteger(right));
        }
        if (leftNumber) {
            return -1;
        }
        if (rightNumber) {
            return 1;
        }
        return left.compareTo(right);
    }
}
