package cn.wyu.timetable

import cn.wyu.timetable.ui.updates.ReleaseTime
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class ReleaseTimeTest {
    @Test fun publishedTimeRetainsSecondsAndUsesTheDevicesTimeZoneIncludingDateRollover() {
        val instant = Instant.parse("2026-10-16T18:45:08Z")
        assertEquals("2026-10-17 02:45:08", ReleaseTime.format(instant, ZoneId.of("Asia/Shanghai")))
        assertEquals("2026-10-16 18:45:08", ReleaseTime.format(instant, ZoneId.of("UTC")))
        assertEquals("2026-10-16 14:45:08", ReleaseTime.format(instant, ZoneId.of("America/New_York")))
    }

    @Test fun unavailablePublishedTimeIsNotReplacedWithAnInventedDate() {
        assertEquals("暂无", ReleaseTime.format(null, ZoneId.of("Asia/Shanghai")))
    }
}
