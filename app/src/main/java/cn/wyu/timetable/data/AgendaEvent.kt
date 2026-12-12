package cn.wyu.timetable.data

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeParseException

data class AgendaEvent(
    val date: String, val title: String, val location: String, val start: Long, val end: Long,
    val exam: Boolean, val deferred: Boolean = false, val seat: String = "",
    val swapped: Boolean = false, val retake: Boolean = false,
    val semester: String = "", val examTag: String? = null,
    val manualId: Long? = null, val notes: String = "", val customTags: List<String> = emptyList(),
    val attendanceExempt: Boolean = false,
    val conflictGroup: String = "", val preferredInConflict: Boolean = false,
    val courseId: Long? = null,
    val examId: String? = null
) {
    val labels: List<String> get() = buildList {
        if (manualId == null) add(if (exam) "考试" else "课程")
        if (exam) {
            if (examTag != null) add(examTag) else if (deferred) add("缓考")
        }
        // 先展示类型和影响安排的状态，再展示授课形式；自定义标签保留选择顺序。
        if (swapped) add("调课")
        if (retake) add("重修")
        if (!exam && manualId == null && retake && attendanceExempt) add("免听")
        if (!exam && manualId == null && location.isBlank()) add("线上")
        if (!exam && manualId == null && location.contains("实验")) add("实验")
        if (manualId != null && AgendaTags.DEFAULT in customTags) add(AgendaTags.DEFAULT)
        addAll(customTags)
    }.filter { it.isNotBlank() }.distinct()

    companion object {
        private val zone = ZoneId.of("Asia/Shanghai")

        internal fun fromRecords(courses: List<StoredCourse>, exams: List<Exam>, tasks: List<ManualAgenda>): List<AgendaEvent> {
            val tags = ExamClassification.tagsForCourses(exams, courses)
            return courses.mapNotNull(::from) + exams.mapNotNull { from(it, tags[it.id]) } + tasks.mapNotNull(::from)
        }

        internal fun millis(date: String, time: String): Long? = try {
            LocalDateTime.of(LocalDate.parse(date), LocalTime.parse(time.take(5)))
                .atZone(zone).toInstant().toEpochMilli()
        } catch (_: DateTimeParseException) {
            null
        }

        fun from(course: StoredCourse): AgendaEvent? {
            val start = millis(course.date, course.startTime) ?: return null
            val end = millis(course.date, course.endTime) ?: return null
            return if (end > start) AgendaEvent(course.date, course.name, course.location, start, end,
                false, swapped = course.isSwapped, retake = course.isRetake,
                attendanceExempt = course.isAttendanceExempt == true, semester = course.semester,
                conflictGroup = course.conflictGroup, preferredInConflict = course.preferredInConflict,
                courseId = course.id) else null
        }

        fun from(task: ManualAgenda): AgendaEvent? {
            if (task.validationError() != null) return null
            val start = millis(task.date, task.startTime) ?: return null
            val end = millis(task.date, task.endTime) ?: return null
            return AgendaEvent(task.date, task.title, task.location, start, end,
                false, manualId = task.id, notes = task.notes, customTags = task.tags)
        }

        fun from(exam: Exam, examTag: String? = null): AgendaEvent? {
            val start = millis(exam.date, exam.startTime) ?: return null
            val end = millis(exam.date, exam.endTime) ?: return null
            val resolvedTag = examTag ?: exam.intrinsicTag
            return if (end > start) AgendaEvent(exam.date, exam.name, exam.location, start, end,
                true, exam.deferred, exam.seat, semester = exam.semester, examTag = resolvedTag, examId = exam.id.takeIf(String::isNotBlank)) else null
        }
    }
}

/** 表头只提示考试和自建日程，标签顺序与日程页一致。 */
object AgendaHeaderMarkers {
    fun labels(events: List<AgendaEvent>): Map<String, List<String>> = events
        .filter { it.exam || it.manualId != null }
        .mapNotNull { event -> event.labels.firstOrNull()?.let { event.date to it } }
        .groupBy({ it.first }, { it.second })
        .mapValues { (_, labels) -> labels.distinct() }
}

object AgendaCountdown {
    data class Result(val label: String, val remaining: Long, val active: Boolean)

    fun select(events: List<AgendaEvent>, now: Long): Result? {
        val current = current(events, now)
        if (current != null) return endResult(current, now)
        return next(events, now)?.let {
            Result(if (it.exam) "距离考试开始" else if (it.manualId != null) "距离下一项日程" else "距离下一次上课", it.start - now, false)
        }
    }

    fun selectEnd(events: List<AgendaEvent>, now: Long): Result? =
        (current(events, now) ?: next(events, now))?.let { endResult(it, now) }

    fun selectNext(events: List<AgendaEvent>, now: Long): Result? = next(events, now)?.let {
        Result(if (it.exam) "距离考试开始" else if (it.manualId != null) "距离下一项日程" else "距离下一次上课", it.start - now, false)
    }

    private fun current(events: List<AgendaEvent>, now: Long): AgendaEvent? {
        var selected: AgendaEvent? = null
        for (event in events) {
            if (event.start > now || event.end <= now) continue
            val best = selected
            if (best == null || event.exam && !best.exam || event.exam == best.exam && event.end < best.end) {
                selected = event
            }
        }
        return selected
    }

    private fun next(events: List<AgendaEvent>, now: Long): AgendaEvent? {
        var selected: AgendaEvent? = null
        for (event in events) {
            if (event.start <= now) continue
            val best = selected
            if (best == null || event.start < best.start || event.start == best.start && event.exam && !best.exam) {
                selected = event
            }
        }
        return selected
    }

    private fun endResult(event: AgendaEvent, now: Long): Result =
        Result(if (event.exam) "距离考试结束" else if (event.manualId != null) "距离日程结束" else "距离这次下课", event.end - now, true)
}

/** 统一计算日程分区状态和下一次需要重绘的时间点。 */
object AgendaTimeline {
    const val COMPLETED = 0
    const val ACTIVE = 1
    const val UPCOMING = 2

    fun phase(event: AgendaEvent, now: Long): Int = when {
        event.end <= now -> COMPLETED
        event.start <= now -> ACTIVE
        else -> UPCOMING
    }

    fun nextBoundary(events: List<AgendaEvent>, now: Long): Long =
        events.flatMap { listOf(it.start, it.end) }.filter { it > now }.minOrNull() ?: Long.MAX_VALUE

    /** Changes whenever an event moves between completed, active, and upcoming sections. */
    fun stateKey(events: List<AgendaEvent>, now: Long): String =
        events.joinToString("|") { "${it.start}:${it.end}:${phase(it, now)}" }
}
