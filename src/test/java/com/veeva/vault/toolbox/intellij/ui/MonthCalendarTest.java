package com.veeva.vault.toolbox.intellij.ui;

import org.junit.Test;

import java.time.DayOfWeek;
import java.time.YearMonth;

import static org.junit.Assert.assertEquals;

/**
 * Tests for {@link MonthCalendar#leadingEmptyCells}, which places the first day of a month under the right weekday.
 */
public class MonthCalendarTest {

    /** December 2026 starts on a Tuesday: one empty cell in a Monday week, two in a Sunday week. */
    @Test
    public void placesFirstDayUnderItsWeekday() {
        YearMonth december2026 = YearMonth.of(2026, 12);
        assertEquals(1, MonthCalendar.leadingEmptyCells(december2026, DayOfWeek.MONDAY));
        assertEquals(2, MonthCalendar.leadingEmptyCells(december2026, DayOfWeek.SUNDAY));
    }

    /** A month that starts on the first day of the week has no empty cells, and one starting the day before has six. */
    @Test
    public void coversWholeWeekRange() {
        YearMonth february2026 = YearMonth.of(2026, 2);
        assertEquals(0, MonthCalendar.leadingEmptyCells(february2026, DayOfWeek.SUNDAY));
        assertEquals(6, MonthCalendar.leadingEmptyCells(february2026, DayOfWeek.MONDAY));
    }
}
