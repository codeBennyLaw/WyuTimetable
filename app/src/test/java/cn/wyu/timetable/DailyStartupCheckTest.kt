package cn.wyu.timetable

import cn.wyu.timetable.sync.DailyStartupCheck
import org.junit.Assert.*
import org.junit.Test

class DailyStartupCheckTest {
    @Test fun foregroundCallbacksDoNotRepeatTheSameDaysScan() {
        val check = DailyStartupCheck()
        assertTrue(check.begin("2026-11-08"))
        assertFalse(check.begin("2026-11-08"))
        check.complete("2026-11-08")
        assertFalse(check.begin("2026-11-08"))
    }

    @Test fun returningFromBackgroundOnTheNextDayStartsANewScan() {
        val check = DailyStartupCheck()
        assertTrue(check.begin("2026-11-08"))
        check.complete("2026-11-08")
        assertTrue(check.begin("2026-11-09"))
    }

    @Test fun crossingMidnightWaitsForTheOldScanWithoutLosingTheNewDaysCheck() {
        val check = DailyStartupCheck()
        assertTrue(check.begin("2026-11-08"))
        assertFalse(check.begin("2026-11-09"))
        check.complete("2026-11-07")
        assertFalse(check.begin("2026-11-09"))
        check.complete("2026-11-08")
        assertTrue(check.begin("2026-11-09"))
    }
}
