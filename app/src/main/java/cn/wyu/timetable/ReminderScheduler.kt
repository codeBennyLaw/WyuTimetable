package cn.wyu.timetable

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import cn.wyu.timetable.reminder.Alarms
import cn.wyu.timetable.data.Exam
import java.time.LocalDateTime
import java.time.ZoneId

object ReminderScheduler {
    const val EXTRA_COURSE = "courseName"
    const val EXTRA_LOCATION = "location"
    const val EXTRA_EXAM = "examName"
    const val EXTRA_EXAM_TIME = "examTime"
    const val EXTRA_SEAT = "seat"
    internal const val EXTRA_OWNER = "reminderOwner"
    private const val MAX_MINUTES = 60

    private const val ALARM_PREFS = "scheduled_course_alarms"
    private const val EXAM_ALARM_PREFS = "scheduled_exam_alarms"
    private const val IDS = "ids"

    @Synchronized internal fun rebuildFromLocalData(context: Context) {
        val prefs = AppCore.prefs
        val owner = AppCore.db.currentOwner()
        if (prefs.reminderEnabled) {
            scheduleAll(context, AppCore.courses.displayedDatedCourses().map { it.toCourse() }, prefs.reminderMinutes, owner)
        } else {
            cancelAll(context, AppCore.courses.allDatedCourses().map { it.toCourse() })
        }
        val exams = AppCore.exams.all()
        if (prefs.examReminderEnabled) {
            scheduleExams(context, exams, prefs.examReminderMinutes, owner)
        } else {
            cancelExams(context, exams)
        }
    }

    private fun scheduleAll(context: Context, courses: List<Course>, minutesBefore: Int, owner: String) {
        cancelAll(context, courses)
        courses.forEach { schedule(context, it, minutesBefore, owner) }
    }

    private fun cancelAll(context: Context, courses: List<Course>) {
        val registry = context.getSharedPreferences(ALARM_PREFS, Context.MODE_PRIVATE)
        val codes = registry.getStringSet(IDS, emptySet()).orEmpty().mapNotNull { it.toIntOrNull() }.toMutableSet()
        codes += courses.map(::requestCode)
        codes.forEach { code ->
            PendingIntent.getBroadcast(context, code, Intent(context, CourseReminderReceiver::class.java), PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.let {
                Alarms.cancel(context, it); it.cancel()
            }
        }
        registry.edit().remove(IDS).apply()
    }

    private fun requestCode(course: Course): Int =
        "${course.date}|${course.dayOfWeek}|${course.periodStart}|${course.name}".hashCode()

    private fun schedule(context: Context, course: Course, minutesBefore: Int, owner: String) {
        val date = course.date.takeIf { it.isNotBlank() } ?: return
        val start = course.startTime.substringBefore("-").trim().takeIf { it.matches(Regex("\\d{1,2}:\\d{2}")) } ?: return
        val dateTime = runCatching { LocalDateTime.parse("$date ${if (start.length == 4) "0$start" else start}", java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) }.getOrNull() ?: return
        val offset = minutesBefore.coerceIn(0, MAX_MINUTES)
        val trigger = dateTime.atZone(ZoneId.of("Asia/Shanghai")).minusMinutes(offset.toLong()).toInstant().toEpochMilli()
        if (trigger <= System.currentTimeMillis()) return
        val intent = Intent(context, CourseReminderReceiver::class.java).apply {
            putExtra(EXTRA_OWNER, owner)
            putExtra(EXTRA_COURSE, course.name); putExtra(EXTRA_LOCATION, course.location)
        }
        val requestCode = requestCode(course)
        val pending = PendingIntent.getBroadcast(context, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val registry = context.getSharedPreferences(ALARM_PREFS, Context.MODE_PRIVATE)
        val ids = registry.getStringSet(IDS, emptySet()).orEmpty().toMutableSet()
        ids += requestCode.toString()
        registry.edit().putStringSet(IDS, ids).apply()
        Alarms.setExact(context, trigger, pending)
    }

    private fun scheduleExams(context: Context, exams: List<Exam>, minutesBefore: Int, owner: String) {
        cancelExams(context, exams)
        exams.forEach { scheduleExam(context, it, minutesBefore, owner) }
    }

    private fun cancelExams(context: Context, exams: List<Exam>) {
        val registry = context.getSharedPreferences(EXAM_ALARM_PREFS, Context.MODE_PRIVATE)
        val codes = registry.getStringSet(IDS, emptySet()).orEmpty().mapNotNull { it.toIntOrNull() }.toMutableSet()
        codes += exams.map(::examRequestCode)
        codes.forEach { code ->
            PendingIntent.getBroadcast(context, code, Intent(context, ExamReminderReceiver::class.java),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.let {
                Alarms.cancel(context, it); it.cancel()
            }
        }
        registry.edit().remove(IDS).apply()
    }

    private fun examRequestCode(exam: Exam): Int =
        "${exam.id}|${exam.date}|${exam.startTime}".hashCode()

    private fun scheduleExam(context: Context, exam: Exam, minutesBefore: Int, owner: String) {
        val date = exam.date.takeIf { it.isNotBlank() } ?: return
        val start = exam.startTime.takeIf { it.matches(Regex("\\d{1,2}:\\d{2}")) } ?: return
        val normalized = if (start.length == 4) "0$start" else start
        val dateTime = runCatching { LocalDateTime.parse("$date $normalized",
            java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) }.getOrNull() ?: return
        val trigger = dateTime.atZone(ZoneId.of("Asia/Shanghai"))
            .minusMinutes(minutesBefore.coerceIn(0, MAX_MINUTES).toLong()).toInstant().toEpochMilli()
        if (trigger <= System.currentTimeMillis()) return
        val intent = Intent(context, ExamReminderReceiver::class.java).apply {
            putExtra(EXTRA_OWNER, owner)
            putExtra(EXTRA_EXAM, exam.name)
            putExtra(EXTRA_EXAM_TIME, "${exam.startTime}-${exam.endTime}")
            putExtra(EXTRA_LOCATION, exam.location)
            putExtra(EXTRA_SEAT, exam.seat)
        }
        val requestCode = examRequestCode(exam)
        val pending = PendingIntent.getBroadcast(context, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val registry = context.getSharedPreferences(EXAM_ALARM_PREFS, Context.MODE_PRIVATE)
        val ids = registry.getStringSet(IDS, emptySet()).orEmpty().toMutableSet()
        ids += requestCode.toString()
        registry.edit().putStringSet(IDS, ids).apply()
        Alarms.setExact(context, trigger, pending)
    }
}
