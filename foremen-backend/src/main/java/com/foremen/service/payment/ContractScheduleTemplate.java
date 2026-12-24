package com.foremen.service.payment;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * FOR-06-07 bug-report R3 #1: the standard contract payment split (document template
 * {@code 160-seed-document-templates.xml}): 10% within 3 days of signing, 40% within 5 days of work start,
 * 45% within 3 days after works worth 50% of the contract, 5% within 3 days after acceptance and the final
 * invoice. Pure: no Spring, no I/O.
 */
public final class ContractScheduleTemplate {

    /** Tranche shares in percent; sums to 100. */
    public static final List<BigDecimal> SHARES = List.of(
            BigDecimal.valueOf(10), BigDecimal.valueOf(40), BigDecimal.valueOf(45), BigDecimal.valueOf(5));

    private ContractScheduleTemplate() {
    }

    /**
     * Due dates for {@link #SHARES}: signing + 3 days, start + 5 days, midpoint of start and end + 3 days,
     * end + 3 days, each forced to be not earlier than the previous one.
     */
    public static List<LocalDate> dates(LocalDate signedDate, LocalDate startDate, LocalDate endDate) {
        long span = ChronoUnit.DAYS.between(startDate, endDate);
        LocalDate midpoint = startDate.plusDays(Math.floorDiv(span, 2L));
        List<LocalDate> raw = List.of(
                signedDate.plusDays(3),
                startDate.plusDays(5),
                midpoint.plusDays(3),
                endDate.plusDays(3));
        List<LocalDate> result = new ArrayList<>(raw.size());
        LocalDate previous = null;
        for (LocalDate d : raw) {
            LocalDate value = previous != null && d.isBefore(previous) ? previous : d;
            result.add(value);
            previous = value;
        }
        return result;
    }
}
