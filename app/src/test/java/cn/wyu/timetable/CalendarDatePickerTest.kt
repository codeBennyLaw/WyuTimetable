package cn.wyu.timetable

import cn.wyu.timetable.ui.dialog.monthDays
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class CalendarDatePickerTest {
    @Test fun mondayFirstCalendarHasSixStableRows() {
        val days = monthDays(YearMonth.of(2025, 7))
        assertEquals(42, days.size)
        assertNull(days[0])
        assertEquals(LocalDate.of(2025, 7, 1), days[1])
        assertEquals(LocalDate.of(2025, 7, 31), days[31])
        assertNull(days[32])
    }

    @Test fun leapYearAndMonthRequiringSixRows() {
        val leap = monthDays(YearMonth.of(2024, 2))
        assertEquals(LocalDate.of(2024, 2, 29), leap.last { it != null })
        val sixRows = monthDays(YearMonth.of(2025, 3))
        assertEquals(LocalDate.of(2025, 3, 31), sixRows[35])
    }
}
