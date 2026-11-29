package com.foremen.service.schedule;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Working half-days of one room: two half-days per day of value, rounded up, at least one. */
public final class RoomValueCalculator {

    private RoomValueCalculator() {
    }

    public static int halfDays(BigDecimal value, BigDecimal dailyOutput) {
        if (value == null || value.signum() <= 0 || dailyOutput == null || dailyOutput.signum() <= 0) {
            return 1;
        }
        int days = value.multiply(BigDecimal.valueOf(2))
                .divide(dailyOutput, 0, RoundingMode.CEILING)
                .intValue();
        return Math.max(1, days);
    }
}
