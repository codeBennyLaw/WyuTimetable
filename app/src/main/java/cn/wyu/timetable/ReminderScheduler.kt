package cn.wyu.timetable

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import cn.wyu.timetable.reminder.Alarms
import java.time.LocalDateTime
import java.time.ZoneId

object ReminderScheduler {
    const val EXTRA_COURSE = "courseName"
    const val EXTRA_LOCATION = "location"
    private const val MAX_MINUTES = 60

    private const val ALARM_PREFS = "scheduled_course_alarms"
    private const val IDS = "ids"

    fun scheduleAll(context: Context, courses: List<Course>, minutesBefore: Int) {
        // 兼容旧版本未登记 ID 的提醒。
        cancelAll(context, AppCore.courses.allDatedCourses().map { it.toCourse() })
        courses.forEach { schedule(context, it, minutesBefore) }
    }

    fun cancelAll(context: Context, courses: List<Course>) {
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

    fun schedule(context: Context, course: Course, minutesBefore: Int) {
        val date = course.date.takeIf { it.isNotBlank() } ?: return
        val start = course.startTime.substringBefore("-").trim().takeIf { it.matches(Regex("\\d{1,2}:\\d{2}")) } ?: return
        val dateTime = runCatching { LocalDateTime.parse("$date ${if (start.length == 4) "0$start" else start}", java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) }.getOrNull() ?: return
        val offset = minutesBefore.coerceIn(0, MAX_MINUTES)
        val trigger = dateTime.atZone(ZoneId.of("Asia/Shanghai")).minusMinutes(offset.toLong()).toInstant().toEpochMilli()
        if (trigger <= System.currentTimeMillis()) return
        val intent = Intent(context, CourseReminderReceiver::class.java).apply {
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
}
