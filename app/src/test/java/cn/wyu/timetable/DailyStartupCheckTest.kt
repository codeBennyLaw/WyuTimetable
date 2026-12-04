package cn.wyu.timetable

import cn.wyu.timetable.sync.DailyStartupCheck
import cn.wyu.timetable.sync.ScanStatus
import org.junit.Assert.*
import org.junit.Test

class DailyStartupCheckTest {
    @Test fun onlySuccessDeduplicatesAndAccountSwitchUsesItsOwnDay() {
        val check = DailyStartupCheck()
        val today = "2026-12-02"
        assertTrue(check.begin(today, "A"))
        check.complete(today, "A", ScanStatus.BUSY)
        assertTrue(check.begin(today, "A"))
        check.complete(today, "A", ScanStatus.FAILED)
        assertTrue(check.begin(today, "A"))
        check.complete(today, "A", ScanStatus.SUCCESS)
        assertFalse(check.begin(today, "A"))
        assertTrue(check.begin(today, "B"))
        check.complete(today, "B", ScanStatus.SUCCESS)
        assertFalse(check.begin(today, "A"))
        assertFalse(check.begin(today, "B"))
    }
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
