package cn.wyu.timetable.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 用户主动划掉课程实时通知后，在该节课结束前不重新发布。 */
class LiveDismissReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val start = intent.getLongExtra(EXTRA_START, 0L)
        val until = intent.getLongExtra(EXTRA_UNTIL, 0L)
        if (start <= 0L || until <= System.currentTimeMillis()) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(start.toString(), until).apply()
    }

    companion object {
        private const val PREFS = "dismissed_course_live_updates"
        const val EXTRA_START = "course_start"
        const val EXTRA_UNTIL = "course_end"

        fun wasDismissed(context: Context, start: Long, now: Long): Boolean {
            if (start <= 0L) return false
            val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val until = preferences.getLong(start.toString(), 0L)
            if (until <= now) {
                if (until != 0L) preferences.edit().remove(start.toString()).apply()
                return false
            }
            return true
        }
    }
}
