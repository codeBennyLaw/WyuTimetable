package cn.wyu.timetable

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import cn.wyu.timetable.reminder.Alarms
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

object ReminderScheduler {
    const val EXTRA_COURSE = "courseName"
    const val EXTRA_LOCATION = "location"
    const val EXTRA_EXAM = "examName"
    const val EXTRA_EXAM_TIME = "examTime"
    const val EXTRA_SEAT = "seat"
    internal const val ACTION_RENEW = "cn.wyu.timetable.RENEW_REMINDER_WINDOW"
    private const val WINDOW_REQUEST = 9205
    internal const val EXTRA_OWNER = "reminderOwner"

    private val zone = ZoneId.of("Asia/Shanghai")
    private val clock = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    private val timePattern = Regex("\\d{1,2}:\\d{2}")

    private data class Entry(val trigger: Long, val extras: Map<String, String>) {
        fun fingerprint(): String {
            val input = buildString {
                append(trigger)
                extras.forEach { (key, value) -> append('|').append(key).append(':').append(value.length).append(':').append(value) }
            }
            return android.util.Base64.encodeToString(MessageDigest.getInstance("SHA-256")
                .digest(input.toByteArray()), android.util.Base64.NO_WRAP)
        }
    }

    @Synchronized internal fun rebuildFromLocalData(context: Context, force: Boolean = false) {
        val prefs = AppCore.prefs
        val snapshot = AppCore.backgroundEvents.read()
        val owner = snapshot.owner
        val now = System.currentTimeMillis()
        val courseMinutes = prefs.reminderMinutes
        val examMinutes = prefs.examReminderMinutes
        val courses = if (!prefs.reminderEnabled) emptyMap() else snapshot.courses.mapNotNull { course ->
            val trigger = trigger(course.date, course.startTime.substringBefore('-').trim(), courseMinutes, now) ?: return@mapNotNull null
            course.id.toString() to Entry(trigger, mapOf(EXTRA_OWNER to owner,
                EXTRA_COURSE to course.name, EXTRA_LOCATION to course.location))
        }.toMap()
        val exams = if (!prefs.examReminderEnabled) emptyMap() else snapshot.exams.mapNotNull { exam ->
            val trigger = trigger(exam.date, exam.startTime, examMinutes, now) ?: return@mapNotNull null
            "${exam.semester}/${exam.id}" to Entry(trigger, mapOf(EXTRA_OWNER to owner, EXTRA_EXAM to exam.name,
                EXTRA_EXAM_TIME to "${exam.startTime}-${exam.endTime}", EXTRA_LOCATION to exam.location, EXTRA_SEAT to exam.seat))
        }.toMap()
        if (AppCore.db.currentOwner() != owner) return
        val window = cn.wyu.timetable.reminder.ReminderWindow.select(
            courses.mapKeys { "course/${it.key}" }.mapValues { it.value.trigger } +
                exams.mapKeys { "exam/${it.key}" }.mapValues { it.value.trigger }, now)
        reconcile(context, "scheduled_course_alarms", CourseReminderReceiver::class.java,
            courses.filterKeys { "course/$it" in window.keys }, force)
        reconcile(context, "scheduled_exam_alarms", ExamReminderReceiver::class.java,
            exams.filterKeys { "exam/$it" in window.keys }, force)
        val renewal = Intent(context, ReminderRebootReceiver::class.java).setAction(ACTION_RENEW)
        if (prefs.reminderEnabled || prefs.examReminderEnabled) {
            val pending = PendingIntent.getBroadcast(context, WINDOW_REQUEST, renewal,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            Alarms.setRecovery(context, window.renewAt, pending)
        } else {
            PendingIntent.getBroadcast(context, WINDOW_REQUEST, renewal,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.let {
                Alarms.cancel(context, it); it.cancel()
            }
        }
    }

    private fun trigger(date: String, time: String, minutes: Int, now: Long): Long? {
        if (date.isBlank() || !timePattern.matches(time)) return null
        return runCatching {
            LocalDateTime.parse("$date ${time.padStart(5, '0')}", clock).atZone(zone)
                .minusMinutes(minutes.coerceIn(0, 60).toLong()).toInstant().toEpochMilli()
        }.getOrNull()?.takeIf { it > now }
    }

    private fun reconcile(context: Context, name: String, receiver: Class<*>, desired: Map<String, Entry>, force: Boolean) {
        val registry = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        val exact = android.os.Build.VERSION.SDK_INT < 31 ||
            context.getSystemService(android.app.AlarmManager::class.java).canScheduleExactAlarms()
        val stored = registry.all
        val exactChanged = stored["exact"] != exact
        val previous = stored.mapNotNull { (key, value) -> (value as? String)?.let { key to it } }.toMap()
        fun intent(id: String) = Intent(context, receiver).setData(
            Uri.Builder().scheme("wyu-reminder").authority(name).appendPath(id).build())
        fun cancel(request: Int, intent: Intent) {
            PendingIntent.getBroadcast(context, request, intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.let {
                Alarms.cancel(context, it)
                it.cancel()
            }
        }

        val edit = registry.edit()
        if (exactChanged) edit.putBoolean("exact", exact)
        val legacy = registry.getStringSet("ids", emptySet()).orEmpty()
        for (request in legacy.mapNotNull(String::toIntOrNull)) cancel(request, Intent(context, receiver))
        if ("ids" in stored) edit.remove("ids")
        val removed = previous.keys - desired.keys
        for (id in removed) {
            cancel(0, intent(id))
            edit.remove(id)
        }
        var updated = removed.isNotEmpty() || "ids" in stored || exactChanged
        for ((id, entry) in desired) {
            val fingerprint = entry.fingerprint()
            if (!force && !exactChanged && previous[id] == fingerprint && PendingIntent.getBroadcast(context, 0, intent(id),
                    PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE) != null) continue
            val broadcast = intent(id).apply { entry.extras.forEach { (key, value) -> putExtra(key, value) } }
            val pending = PendingIntent.getBroadcast(context, 0, broadcast,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            if (Alarms.setExact(context, entry.trigger, pending)) edit.putString(id, fingerprint)
            else {
                pending.cancel()
                edit.remove(id)
            }
            updated = true
        }
        if (updated) edit.apply()
    }
}
