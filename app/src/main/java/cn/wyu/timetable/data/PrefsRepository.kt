package cn.wyu.timetable.data

import cn.wyu.timetable.reminder.LiveNotificationWindow

/** 管理数据库中的类型化设置。 */
class PrefsRepository(private val db: TimetableDb) {

    companion object {
        const val THEME_LIGHT = "light"
        const val THEME_DARK = "dark"
        const val THEME_SYSTEM = "system"
        const val MIN_FONT_PERCENT = 80
        const val MAX_FONT_PERCENT = 130
        const val FONT_PERCENT_STEP = 5
        const val DEFAULT_FONT_PERCENT = 100
        const val MIN_ANIMATION_DURATION_MILLIS = 100
        const val MAX_ANIMATION_DURATION_MILLIS = 500
        const val ANIMATION_DURATION_STEP_MILLIS = 50
        const val DEFAULT_ANIMATION_DURATION_MILLIS = 300

        private fun normalizeAnimationDuration(value: Int): Int =
            ((value.coerceIn(MIN_ANIMATION_DURATION_MILLIS, MAX_ANIMATION_DURATION_MILLIS) +
                ANIMATION_DURATION_STEP_MILLIS / 2) / ANIMATION_DURATION_STEP_MILLIS) * ANIMATION_DURATION_STEP_MILLIS

/** 两种提醒共用提前分钟数。 */
        const val MIN_LEAD = 10
        const val MAX_LEAD = 60
    }

    fun getString(key: String, default: String = ""): String = db.preferenceCache.get(key, default)

    fun putString(key: String, value: String) = db.preferenceCache.put(key, value)

    fun getInt(key: String, default: Int): Int = getString(key, "").toIntOrNull() ?: default
    fun putInt(key: String, value: Int) = putString(key, value.toString())
    fun getBool(key: String, default: Boolean): Boolean = getString(key, "").toBooleanStrictOrNull() ?: default
    fun putBool(key: String, value: Boolean) = putString(key, value.toString())

    var themeMode: String
        get() = getString("themeMode", THEME_SYSTEM)
        set(value) = putString("themeMode", value)

    var appFontPercent: Int
        get() = getInt("appFontPercent", DEFAULT_FONT_PERCENT).coerceIn(MIN_FONT_PERCENT, MAX_FONT_PERCENT)
        set(value) = putInt("appFontPercent", value.coerceIn(MIN_FONT_PERCENT, MAX_FONT_PERCENT))

    var animationDurationMillis: Int
        get() = normalizeAnimationDuration(getInt("animationDurationMillis", DEFAULT_ANIMATION_DURATION_MILLIS))
        set(value) = putInt("animationDurationMillis", normalizeAnimationDuration(value))

    var dailyQueryEnabled: Boolean
        get() = getBool("dailyQueryEnabled", true)
        set(value) = putBool("dailyQueryEnabled", value)

    var reminderEnabled: Boolean
        get() = getBool("reminderEnabled", false)
        set(value) = putBool("reminderEnabled", value)

    var reminderMinutes: Int
        get() = getInt("reminderMinutes", 15).coerceIn(10, 60)
        set(value) = putInt("reminderMinutes", value.coerceIn(10, 60))

    var examReminderEnabled: Boolean
        get() = getBool("examReminderEnabled", false)
        set(value) = putBool("examReminderEnabled", value)

    var examReminderMinutes: Int
        get() = getInt("examReminderMinutes", 30).coerceIn(MIN_LEAD, MAX_LEAD)
        set(value) = putInt("examReminderMinutes", value.coerceIn(MIN_LEAD, MAX_LEAD))

    var liveNotificationEnabled: Boolean
        get() = getBool("liveNotifEnabled", false)
        set(value) = putBool("liveNotifEnabled", value)

    var liveEndNotificationEnabled: Boolean
        get() = getBool("liveEndNotifEnabled", false)
        set(value) = putBool("liveEndNotifEnabled", value)

    var liveExamNotificationEnabled: Boolean
        get() = getBool("liveExamNotifEnabled", false)
        set(value) = putBool("liveExamNotifEnabled", value)

    var liveExamLeadMinutes: Int
        get() = getInt("liveExamLeadMinutes", 30).coerceIn(MIN_LEAD, MAX_LEAD)
        set(value) {
            val duration = liveExamDurationMinutes
            val lead = value.coerceIn(MIN_LEAD, MAX_LEAD)
            putInt("liveExamLeadMinutes", lead)
            putInt("liveExamDurationMinutes", duration.coerceIn(1, lead))
        }

    var liveExamDurationMinutes: Int
        get() = getInt("liveExamDurationMinutes", 30).coerceIn(1, liveExamLeadMinutes)
        set(value) = putInt("liveExamDurationMinutes", value.coerceIn(1, liveExamLeadMinutes))

    internal fun saveLiveTiming(leadMinutes: Int, durationMinutes: Int, exam: Boolean) {
        val lead = leadMinutes.coerceIn(MIN_LEAD, MAX_LEAD)
        db.withTransaction {
            putInt(if (exam) "liveExamLeadMinutes" else "liveLeadMinutes", lead)
            putInt(if (exam) "liveExamDurationMinutes" else "liveDurationMinutes", durationMinutes.coerceIn(1, lead))
        }
    }

    /** 上课提示提前显示的分钟数。 */
    var liveLeadMinutes: Int
        get() = getInt("liveLeadMinutes", 30).coerceIn(MIN_LEAD, MAX_LEAD)
        set(value) {
    // 先按旧提前时间迁移，再保存新设置。
            val duration = liveDurationMinutes
            val lead = value.coerceIn(MIN_LEAD, MAX_LEAD)
            putInt("liveLeadMinutes", lead)
            putInt("liveDurationMinutes", duration.coerceIn(1, lead))
        }

/** 打开后可见的分钟数，不超过上课时间。 */
    var liveDurationMinutes: Int
        get() {
            val lead = liveLeadMinutes
            val stored = getString("liveDurationMinutes").toIntOrNull()
            if (stored != null) return stored.coerceIn(1, lead)
    // 旧值表示课前偏移，不是持续时长，只迁移一次。
            val duration = LiveNotificationWindow.migrateDurationMinutes(
                lead, getInt("liveDismissMinutes", 0))
            putInt("liveDurationMinutes", duration)
            return duration
        }
        set(value) = putInt("liveDurationMinutes", value.coerceIn(1, liveLeadMinutes))

    var selectedSemester: String
        get() = getString("selectedSemester", "")
        set(value) = putString("selectedSemester", value)

    fun lastWeek(semester: String): Int = getInt("lastWeek:$semester", 0)
    fun setLastWeek(semester: String, week: Int) = putInt("lastWeek:$semester", week)

    var migratedV1: Boolean
        get() = getBool("migratedV1", false)
        set(value) = putBool("migratedV1", value)
}
