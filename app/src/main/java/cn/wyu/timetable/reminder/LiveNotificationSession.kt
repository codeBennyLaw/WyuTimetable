package cn.wyu.timetable.reminder

import android.content.Context
import java.util.UUID

/** 同一窗口的进度更新复用标识；换窗口或重新显示时使用新的系统通知键。 */
internal object LiveNotificationSession {
    private const val PREFS = "active_course_live_session"

    data class Session(val identity: String, val tag: String, val window: LiveNotificationWindow.Window)

    fun currentTag(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("tag", null)

    fun prepare(context: Context, identity: String, window: LiveNotificationWindow.Window): Session {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val tag = prefs.getString("tag", null)?.takeIf {
            prefs.getString("identity", null) == identity &&
                prefs.getLong("opens", 0L) == window.opensAt && prefs.getLong("closes", 0L) == window.closesAt
        } ?: "course-live:${UUID.randomUUID()}"
        return Session(identity, tag, window)
    }

    fun commit(context: Context, session: Session) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString("tag", null) == session.tag) return
        prefs.edit().putString("identity", session.identity).putString("tag", session.tag)
            .putLong("opens", session.window.opensAt).putLong("closes", session.window.closesAt).apply()
    }

    fun isCurrent(context: Context, tag: String?, now: Long): Boolean {
        if (tag == null) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getString("tag", null) == tag &&
            now >= prefs.getLong("opens", Long.MAX_VALUE) && now < prefs.getLong("closes", 0L)
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }
}
