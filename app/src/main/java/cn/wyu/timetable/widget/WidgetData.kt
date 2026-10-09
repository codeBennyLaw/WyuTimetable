package cn.wyu.timetable.widget

import cn.wyu.timetable.data.StoredCourse
import cn.wyu.timetable.data.Exam
import cn.wyu.timetable.data.AgendaEvent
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
    fun groupByDay(courses: List<StoredCourse>, exams: List<Exam> = emptyList(),
                   weekDates: Map<Int, String> = emptyMap()): List<Item> {
        val out = mutableListOf<Item>()
        (1..7).forEach { day ->
            val rows = courses.filter { it.dayOfWeek == day }.map { course ->
                course.startTime to Item.CourseRow(
                    time = "${course.periodStart}-${course.periodEnd}节", name = course.name,
                    location = course.location, clockRange = courseClockRange(course))
            } + exams.filter { it.date == weekDates[day] }.map { exam ->
                exam.startTime to Item.CourseRow(
                    time = if (exam.deferred) "缓考" else "考试", name = exam.name,
                    location = listOf(exam.location, exam.seat.takeIf { it.isNotBlank() }?.let { "座位 $it" })
                        .filterNotNull().filter { it.isNotBlank() }.joinToString(" · "),
                    clockRange = "${exam.startTime}-${exam.endTime}")
            }
            if (rows.isEmpty()) return@forEach
            out += Item.Header(dayNames[day - 1])
            out += rows.sortedBy { it.first }.map { it.second }
        }
        return out
    }

    /** 获取今天和明天尚未下课的课程。 */
    fun upcoming(courses: List<StoredCourse>, today: LocalDate, nowMillis: Long,
                 exams: List<Exam> = emptyList()): List<Item> {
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
            val examRows = exams.filter { it.date == date.toString() }.mapNotNull { exam ->
                val event = AgendaEvent.from(exam) ?: return@mapNotNull null
                if (event.end <= nowMillis) return@mapNotNull null
                event.start to Item.CourseRow(
                    time = if (exam.deferred) "缓考 ${exam.startTime}" else "考试 ${exam.startTime}",
                    name = exam.name, location = listOf(exam.location,
                        exam.seat.takeIf { it.isNotBlank() }?.let { "座位 $it" })
                        .filterNotNull().filter { it.isNotBlank() }.joinToString(" · "))
            }
            if (rows.isEmpty() && examRows.isEmpty()) return@forEach
            out += Item.Header(label)
            out += (rows.map { (start, _, course) ->
                start to Item.CourseRow(time = LiveNotificationManager.formatTime(start),
                    name = course.name, location = course.location)
            } + examRows).sortedBy { it.first }.map { it.second }
        }
        return out
    }
}
