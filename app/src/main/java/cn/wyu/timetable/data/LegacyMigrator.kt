package cn.wyu.timetable.data

import android.content.Context
import cn.wyu.timetable.Course
import org.json.JSONObject

/** 首次启动时把旧 SharedPreferences 数据迁移到 SQLite。 */
object LegacyMigrator {
    private const val LEGACY_SCHEMA = 8

    fun migrateIfNeeded(context: Context, prefs: PrefsRepository, courses: TimetableRepository) {
        if (prefs.migratedV1) return
        val legacy = context.getSharedPreferences("timetable", Context.MODE_PRIVATE)
        val old = runCatching {
            val snapshot = legacy.getString("snapshot", null)?.let(::JSONObject)
            if (snapshot?.optInt("schemaVersion", 0) != LEGACY_SCHEMA) emptyList()
            else {
                snapshot.optJSONArray("courses")?.let { array ->
                    (0 until array.length()).map { Course.fromJson(array.getJSONObject(it)) }
                }.orEmpty()
            }
        }.getOrDefault(emptyList())
        if (old.isNotEmpty()) {
            old.forEach { course -> insertLegacy(courses, course) }
            prefs.reminderMinutes = legacy.getInt("reminderMinutes", 15)
            prefs.reminderEnabled = legacy.getBoolean("reminderEnabled", false)
        }
        prefs.migratedV1 = true
        legacy.edit().clear().apply()
    }

    private fun insertLegacy(courses: TimetableRepository, course: Course) {
        val periods = course.periods.ifEmpty { (course.periodStart..course.periodEnd).toSet() }
        val csv = periods.sorted().joinToString(",")
        val (identity, hash) = courses.keysFor(
            course.semester, course.week, course.date, course.dayOfWeek,
            course.periodStart, course.periodEnd, course.name, course.teacher,
            course.location, course.startTime, course.endTime, csv
        )
        courses.insertUnownedLegacy(
            StoredCourse(
                semester = course.semester,
                week = course.week,
                dayOfWeek = course.dayOfWeek,
                periodStart = course.periodStart,
                periodEnd = course.periodEnd,
                periods = periods,
                name = course.name,
                teacher = course.teacher,
                location = course.location,
                date = course.date,
                startTime = course.startTime,
                endTime = course.endTime,
                raw = course.rawText,
                origin = StoredCourse.ORIGIN_API,
                userState = StoredCourse.STATE_UNTOUCHED,
                identityKey = identity,
                contentHash = hash
            )
        )
    }
}
