package cn.wyu.timetable.widget

import cn.wyu.timetable.data.StoredCourse
import cn.wyu.timetable.data.Exam
import cn.wyu.timetable.data.ManualAgenda
import cn.wyu.timetable.data.AgendaEvent
import cn.wyu.timetable.data.ExamClassification
import cn.wyu.timetable.net.TimetableParser
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** 生成两个桌面组件共用的数据列表。 */
object WidgetData {
    sealed class Item {
        data class Header(val label: String, val date: String = "") : Item()
        data class CourseRow(val time: String, val name: String, val location: String,
            val clockRange: String = "", val labels: String = "", val date: String = "") : Item()
    }

    const val EXTRA_SNAPSHOT = "cn.wyu.timetable.widget.AGENDA_SNAPSHOT"

    fun encodeSnapshot(items: List<Item>): String = org.json.JSONArray().apply {
        items.forEach { item -> put(org.json.JSONObject().apply {
            when (item) {
                is Item.Header -> { put("type", "header"); put("label", item.label); put("date", item.date) }
                is Item.CourseRow -> {
                    put("type", "row"); put("time", item.time); put("name", item.name)
                    put("location", item.location); put("clock", item.clockRange)
                    put("labels", item.labels); put("date", item.date)
                }
            }
        }) }
    }.toString()

    fun decodeSnapshot(value: String): List<Item> = org.json.JSONArray(value).let { array ->
        (0 until array.length()).map { index ->
            val row = array.getJSONObject(index)
            if (row.getString("type") == "header") Item.Header(row.getString("label"), row.getString("date"))
            else Item.CourseRow(row.getString("time"), row.getString("name"), row.getString("location"),
                row.getString("clock"), row.getString("labels"), row.getString("date"))
        }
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
                   weekDates: Map<Int, String> = emptyMap(),
                   courseNamesBySemester: Map<String, Set<String>> = emptyMap(),
                   examTags: Map<String, String>? = null): List<Item> {
        val out = mutableListOf<Item>()
        val tags = examTags ?: ExamClassification.tags(exams, courseNamesBySemester)
        (1..7).forEach { day ->
            val rows = courses.filter { it.dayOfWeek == day }.map { course ->
                course.startTime to Item.CourseRow(
                    time = "${course.periodStart}-${course.periodEnd}节", name = course.name,
                    location = course.location, clockRange = courseClockRange(course), date = course.date)
            } + exams.filter { it.date == weekDates[day] }.map { exam ->
                exam.startTime to Item.CourseRow(
                    time = if (exam.deferred) "缓考" else "考试", name = exam.name,
                    location = listOf(exam.location, exam.seat.takeIf { it.isNotBlank() }?.let { "座位 $it" })
                        .filterNotNull().filter { it.isNotBlank() }.joinToString(" · "),
                    clockRange = "${exam.startTime}-${exam.endTime}",
                    labels = listOf("考试", tags[exam.id] ?: exam.intrinsicTag ?: "缓考".takeIf { exam.deferred })
                        .filterNotNull().joinToString(" · "),
                    date = exam.date)
            }
            if (rows.isEmpty()) return@forEach
            out += Item.Header(dayNames[day - 1])
            out += rows.sortedBy { it.first }.map { it.second }
        }
        return out
    }

    /** 获取未来最近一个仍有未结束日程的日期。 */
    fun upcoming(courses: List<StoredCourse>, today: LocalDate, nowMillis: Long,
                 exams: List<Exam> = emptyList(), tasks: List<ManualAgenda> = emptyList(),
                 classifyExams: ((List<Exam>) -> Map<String, String>)? = null): List<Item> {
        val courseEvents = courses.mapNotNull(AgendaEvent::from)
        val examEvents = exams.mapNotNull { exam -> AgendaEvent.from(exam)?.let { exam to it } }
        val manualEvents = tasks.mapNotNull(AgendaEvent::from)
        val nearestDate = (courseEvents.asSequence() + examEvents.asSequence().map { it.second } + manualEvents.asSequence())
            .filter { it.end > nowMillis && it.date >= today.toString() }
            .map { LocalDate.parse(it.date) }
            .minOrNull() ?: return emptyList()
        val dateText = nearestDate.toString()
        val days = java.time.temporal.ChronoUnit.DAYS.between(today, nearestDate)
        val label = when (days) {
            0L -> "今天"
            1L -> "明天"
            2L -> "后天"
            else -> "${days}天后"
        }
        fun shown(event: AgendaEvent) = event.date == dateText && event.end > nowMillis
        val dayExams = examEvents.filter { shown(it.second) }
        val tags = if (dayExams.isEmpty()) emptyMap() else classifyExams?.invoke(dayExams.map { it.first })
            ?: ExamClassification.tagsForCourses(exams, courses)
        val rows = (courseEvents.filter(::shown) + dayExams.map { (exam, event) ->
            tags[exam.id]?.let { event.copy(examTag = it) } ?: event
        } + manualEvents.filter(::shown)).sortedWith(compareBy<AgendaEvent> { it.start }.thenBy { it.title })
            .map { event ->
                val start = java.time.Instant.ofEpochMilli(event.start).atZone(java.time.ZoneId.of("Asia/Shanghai"))
                val end = java.time.Instant.ofEpochMilli(event.end).atZone(java.time.ZoneId.of("Asia/Shanghai"))
                val location = listOf(event.location, event.seat.takeIf { it.isNotBlank() }?.let { "座位 $it" })
                    .filterNotNull().filter { it.isNotBlank() }.joinToString(" · ")
                Item.CourseRow(
                    time = start.format(clockFormatter), name = event.title, location = location,
                    clockRange = "${start.format(clockFormatter)}-${end.format(clockFormatter)}",
                    labels = event.labels.joinToString(" · "), date = dateText)
            }
        return listOf(Item.Header(label, dateText)) + rows
    }
}
