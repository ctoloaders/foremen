package com.foremen.service.gdriveimport.writer;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;

import com.foremen.service.gdriveimport.parse.ParseModel.ScheduleCategory;

/**
 * FOR-05-04b task 4.7 - the pure rules of the schedule writer: the half-day conversion of {@code Start}/{@code End},
 * which categories get a bar, and the Gantt cross-check.
 *
 * <p>Validates: Requirements 9.1
 */
class ScheduleHalfDaysTest {

    private static final LocalDate ANCHOR = LocalDate.of(2025, 11, 6);

    private static LocalDate day(int d) {
        return LocalDate.of(2025, 11, d);
    }

    @Test
    void firstCategoryStartsAtHalfDayOneAndLastsTwoHalfDaysPerDay() {
        // Start = project start, one day: the first day is half-days 1 and 2.
        assertThat(ScheduleSectionWriter.halfDays(ANCHOR, day(6), day(7))).containsExactly(1, 2);
    }

    @Test
    void laterCategoryIsOffsetByTwoHalfDaysPerDay() {
        // Nov 9 is three days after the anchor: half-day 7; Nov 9 to Nov 11 is two days: 4 half-days.
        assertThat(ScheduleSectionWriter.halfDays(ANCHOR, day(9), day(11))).containsExactly(7, 4);
        // Ten days of tiles.
        assertThat(ScheduleSectionWriter.halfDays(ANCHOR, day(13), day(23))).containsExactly(15, 20);
    }

    @Test
    void zeroLengthBarIsOneHalfDay() {
        assertThat(ScheduleSectionWriter.halfDays(ANCHOR, day(23), day(23))).containsExactly(35, 1);
    }

    @Test
    void endBeforeStartGivesTheShortestBar() {
        assertThat(ScheduleSectionWriter.halfDays(ANCHOR, day(10), day(8))[1]).isEqualTo(1);
    }

    @Test
    void startBeforeTheAnchorIsClampedToTheFirstHalfDay() {
        assertThat(ScheduleSectionWriter.halfDays(ANCHOR, day(1), day(8))).containsExactly(1, 14);
    }

    @Test
    void longSpanKeepsTheWholeWindow() {
        // Nov 6 to Dec 1 is 25 days.
        assertThat(ScheduleSectionWriter.halfDays(ANCHOR, day(6), LocalDate.of(2025, 12, 1))).containsExactly(1, 50);
    }

    @Test
    void categoryWithZeroDaysAndZeroValueGetsNoBar() {
        ScheduleCategory empty = new ScheduleCategory(12, "DODATKI", BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, null, null, BigDecimal.ZERO, day(1), day(1));
        ScheduleCategory byValue = new ScheduleCategory(8, "GŁADZIE", BigDecimal.ZERO, new BigDecimal("12884.79"),
                new BigDecimal("12884.79"), null, null, BigDecimal.ZERO, day(23), day(23));
        ScheduleCategory byDays = new ScheduleCategory(1, "PRACE", BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, null, null, BigDecimal.ONE, day(6), day(7));
        assertThat(ScheduleSectionWriter.hasWork(empty)).isFalse();
        assertThat(ScheduleSectionWriter.hasWork(byValue)).isTrue();
        assertThat(ScheduleSectionWriter.hasWork(byDays)).isTrue();
    }

    @Test
    void ganttAgreesOnStartAndEndOrTheLastWorkedDay() {
        assertThat(ScheduleSectionWriter.ganttAgrees(day(9), day(11), day(9), day(11))).isTrue();
        assertThat(ScheduleSectionWriter.ganttAgrees(day(9), day(11), day(9), day(10))).isTrue();
        assertThat(ScheduleSectionWriter.ganttAgrees(day(9), day(11), day(10), day(11))).isFalse();
        assertThat(ScheduleSectionWriter.ganttAgrees(day(9), day(11), day(9), day(15))).isFalse();
        assertThat(ScheduleSectionWriter.ganttAgrees(day(9), day(11), null, null)).isFalse();
    }
}
