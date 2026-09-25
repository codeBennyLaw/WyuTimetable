package cn.wyu.timetable

import cn.wyu.timetable.data.StoredCourse
import cn.wyu.timetable.widget.WidgetData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class WidgetDataTest {

    private fun course(day: Int, start: Int, date: String, name: String) = StoredCourse(
        semester = "202601", week = 1, dayOfWeek = day, periodStart = start, periodEnd = start + 1,
        periods = setOf(start, start + 1), name = name, date = date,
        startTime = "08:15:00", endTime = "09:50:00", location = "北主楼"
    )

    @Test
    fun groupsByWeekdayInOrder() {
        val items = WidgetData.groupByDay(
            listOf(course(2, 1, "2026-09-01", "周二课"), course(1, 3, "2026-08-31", "周一课"))
        )
        assertEquals(4, items.size)
        assertEquals("周一", (items[0] as WidgetData.Item.Header).label)
        assertTrue((items[1] as WidgetData.Item.CourseRow).text.contains("周一课"))
        assertEquals("周二", (items[2] as WidgetData.Item.Header).label)
    }

    @Test
    fun upcomingKeepsCoursesUntilTheyEnd() {
        val today = LocalDate.parse("2026-09-01")
        val now = LocalDate.parse("2026-09-01").atTime(9, 0)
            .atZone(java.time.ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()
        val items = WidgetData.upcoming(
            listOf(
                course(2, 1, "2026-09-01", "进行中").copy(startTime = "08:15:00", endTime = "09:50:00"),
                course(2, 5, "2026-09-01", "下午课").copy(startTime = "14:30:00", endTime = "16:05:00"),
                course(2, 7, "2026-09-01", "已结束").copy(startTime = "07:00:00", endTime = "08:00:00"),
                course(3, 1, "2026-09-02", "明天课")
            ),
            today, now
        )
        val texts = items.filterIsInstance<WidgetData.Item.CourseRow>().map { it.text }
        assertEquals(3, texts.size)
        assertTrue(texts.any { it.contains("进行中") })
        assertTrue(texts.none { it.contains("已结束") })
    }
}
