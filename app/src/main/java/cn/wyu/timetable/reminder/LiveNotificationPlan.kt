package cn.wyu.timetable.reminder

import cn.wyu.timetable.data.BackgroundEvents
import cn.wyu.timetable.data.Exam
import cn.wyu.timetable.data.ManualAgenda
import cn.wyu.timetable.data.StoredCourse
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 计算本地课程和考试的提醒时间窗口。 */
internal data class LiveNotificationPlan(
    val settings: Settings,
    val createdAt: Long,
    val nextDay: Long,
    val entries: List<Entry>,
    val owner: String
) {
    enum class Phase(val label: String, val action: String) {
        START("距离上课", "上课"), END("距离下课", "下课"), EXAM("距离考试", "考试")
    }

    data class Entry(
        val event: String, val title: String, val location: String, val time: String,
        val start: Long, val target: Long, val phase: Phase, val window: LiveNotificationWindow.Window
    ) {
        val exam: Boolean get() = phase == Phase.EXAM
        val identity: String get() = "$event:${phase.name}"
    }

    data class Timing(val lead: Int, val duration: Int) {
        fun window(start: Long) = LiveNotificationWindow.forClass(start, lead, duration)
    }

    data class Settings(
        val classStart: Timing?, val classEndEnabled: Boolean, val exam: Timing?
    )

    companion object {
        private val zone = ZoneId.of("Asia/Shanghai")
        private val eventTimeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

        fun build(snapshot: BackgroundEvents.Snapshot, settings: Settings, now: Long, nextDay: Long): LiveNotificationPlan {
            val entries = buildList {
                val courses = if (settings.classStart != null || settings.classEndEnabled)
                    snapshot.courses else emptyList()
                courses.forEach { course ->
                    val start = startEpochMillis(course) ?: return@forEach
                    val event = courseEvent(course, start)
                    settings.classStart?.let { timing ->
                        val window = timing.window(start)
                        if (window.closesAt > now) add(Entry(event, course.name, course.location,
                            course.startTime.take(5), start, start, Phase.START, window))
                    }
                    if (settings.classEndEnabled) {
                        val end = endEpochMillis(course) ?: return@forEach
                        if (end > start && end > now) add(Entry(event, course.name, course.location,
                            course.endTime.take(5), start, end, Phase.END, LiveNotificationWindow.Window(start, end)))
                    }
                }
                settings.exam?.let { timing ->
                    val exams = snapshot.exams + snapshot.tasks.mapNotNull(ManualAgenda::asExam)
                    exams.forEach { exam ->
                        val start = examStart(exam) ?: return@forEach
                        val window = timing.window(start)
                        if (window.closesAt > now) add(Entry(examEvent(exam, start), exam.name, exam.location,
                            exam.startTime.take(5), start, start, Phase.EXAM, window))
                    }
                }
            }
            return LiveNotificationPlan(settings, now, nextDay, entries, snapshot.owner)
        }

        fun courseEvent(course: StoredCourse, start: Long? = startEpochMillis(course)): String =
            "course:${course.id}:$start"

        fun examEvent(exam: Exam, start: Long? = examStart(exam)): String = "exam:${exam.id}:$start"

        fun startEpochMillis(course: StoredCourse): Long? = epochMillis(course.date, course.startTime)

        fun endEpochMillis(course: StoredCourse): Long? = epochMillis(course.date, course.endTime)

        private fun examStart(exam: Exam): Long? = epochMillis(exam.date, exam.startTime)

        private fun epochMillis(date: String, time: String): Long? = runCatching {
            LocalDateTime.parse("$date ${time.take(5)}", eventTimeFormat).atZone(zone).toInstant().toEpochMilli()
        }.getOrNull()
    }
}
