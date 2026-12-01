package com.foremen.service.estimate.matrix;

import java.math.BigInteger;

/**
 * Orders catalog work codes so dotted segments compare as numbers:
 * {@code 1.1}, {@code 1.2}, … {@code 1.9}, {@code 1.10}, {@code 1.11}.
 * A missing code sorts after every code.
 */
public final class WorkCodeOrder {

    private WorkCodeOrder() {
    }

    /** {@code null} and blank codes sort last. Equal numeric segments compare equal ({@code 1.01} == {@code 1.1}). */
    public static int compare(String left, String right) {
        boolean leftBlank = left == null || left.isBlank();
        boolean rightBlank = right == null || right.isBlank();
        if (leftBlank && rightBlank) {
            return 0;
        }
        if (leftBlank) {
            return 1;
        }
        if (rightBlank) {
            return -1;
        }
        String[] a = left.trim().split("\\.", -1);
        String[] b = right.trim().split("\\.", -1);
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
        boolean leftNumber = isNumber(left);
        boolean rightNumber = isNumber(right);
        if (leftNumber && rightNumber) {
            return new BigInteger(left).compareTo(new BigInteger(right));
        }
        return left.compareTo(right);
    }

    private static boolean isNumber(String segment) {
        if (segment.isEmpty()) {
            return false;
        }
        for (int i = 0; i < segment.length(); i++) {
            if (!Character.isDigit(segment.charAt(i))) {
                return false;
            }
        }
        return true;
    }
}
