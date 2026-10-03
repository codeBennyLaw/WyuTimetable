package cn.wyu.timetable.widget

import cn.wyu.timetable.data.StoredCourse
import cn.wyu.timetable.reminder.LiveNotificationManager
import cn.wyu.timetable.net.TimetableParser
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** 生成两个桌面组件共用的数据列表。 */
object WidgetData {
    sealed class Item {
        data class Header(val label: String) : Item()
        data class CourseRow(val time: String, val name: String, val location: String,
            val clockRange: String = "") : Item()
    }

    private val dayNames = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
    private val clockPattern = Regex("(\\d{1,2})[:：](\\d{2})")
    private val clockFormatter = DateTimeFormatter.ofPattern("HH:mm")

    /** 起止钟点使用课程本身的时间；旧数据缺失时才按首末节课的实际下课时间补齐。 */
    private fun courseClockRange(course: StoredCourse): String {
        fun clock(value: String): String? {
            val match = clockPattern.find(value) ?: return null
            return runCatching {
                LocalTime.of(match.groupValues[1].toInt(), match.groupValues[2].toInt())
                    .format(clockFormatter)
            }.getOrNull()
        }
        fun sectionClock(minutes: Int?): String? = minutes?.let {
            LocalTime.of(it / 60, it % 60).format(clockFormatter)
        }
        val start = clock(course.startTime)
            ?: sectionClock(TimetableParser.sectionStartMinutes.getOrNull(course.periodStart - 1))
        val endTime = if (course.origin == StoredCourse.ORIGIN_MANUAL) {
            TimetableParser.correctedManualEndTime(course.periodEnd, course.endTime)
        } else course.endTime
        val end = clock(endTime)
            ?: sectionClock(TimetableParser.sectionEndMinutes(course.periodEnd))
        return if (start != null && end != null && end > start) "$start–$end" else ""
    }

    /** 按星期分组本周课程。 */
    fun groupByDay(courses: List<StoredCourse>): List<Item> {
        val out = mutableListOf<Item>()
        (1..7).forEach { day ->
            val rows = courses.filter { it.dayOfWeek == day }
                .sortedBy { it.periodStart }
            if (rows.isEmpty()) return@forEach
            out += Item.Header(dayNames[day - 1])
            rows.forEach { course ->
                out += Item.CourseRow(
                    time = "${course.periodStart}–${course.periodEnd}节",
                    name = course.name,
                    location = course.location,
                    clockRange = courseClockRange(course)
                )
            }
        }
        return out
    }

    /** 获取今天和明天尚未下课的课程。 */
    fun upcoming(courses: List<StoredCourse>, today: LocalDate, nowMillis: Long): List<Item> {
        val out = mutableListOf<Item>()
        listOf(today to "今天", today.plusDays(1) to "明天").forEach { (date, label) ->
            val rows = courses.filter { it.date == date.toString() }
                .mapNotNull { course ->
                    val start = LiveNotificationManager.startEpochMillis(course) ?: return@mapNotNull null
                    val end = LiveNotificationManager.endEpochMillis(course) ?: return@mapNotNull null
                    // 已开始但尚未下课的课程也应保留在组件中。
                    if (end > nowMillis) Triple(start, end, course) else null
                }
                .sortedBy { it.first }
            if (rows.isEmpty()) return@forEach
            out += Item.Header(label)
            rows.forEach { (start, _, course) ->
                out += Item.CourseRow(
                    time = LiveNotificationManager.formatTime(start),
                    name = course.name,
                    location = course.location
                )
            }
        }
        return out
    }
}
