package cn.wyu.timetable.reminder

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** 同一窗口的进度更新复用标识；换窗口或重新显示时使用新的系统通知键。 */
internal object LiveNotificationSession {
    private const val PREFS = "active_course_live_session"

    data class Session(val identity: String, val event: String, val tag: String,
        val window: LiveNotificationWindow.Window)

    fun all(context: Context): List<Session> {
        val json = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("sessions", null)
            ?: return emptyList()
        return runCatching {
            val rows = JSONArray(json)
            List(rows.length()) { index ->
                val row = rows.getJSONObject(index)
                Session(row.getString("identity"), row.getString("event"), row.getString("tag"),
                    LiveNotificationWindow.Window(row.getLong("opens"), row.getLong("closes")))
            }
        }.getOrDefault(emptyList())
    }

    fun prepare(previous: List<Session>, identity: String, event: String,
        window: LiveNotificationWindow.Window): Session =
        previous.firstOrNull { it.identity == identity && it.event == event && it.window == window }
            ?: Session(identity, event, "course-live:${UUID.randomUUID()}", window)

    fun replace(context: Context, sessions: List<Session>) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val rows = JSONArray()
        sessions.forEach { session -> rows.put(JSONObject().apply {
            put("identity", session.identity); put("event", session.event); put("tag", session.tag)
            put("opens", session.window.opensAt); put("closes", session.window.closesAt)
        }) }
        val json = rows.toString()
        if (prefs.getString("sessions", null) != json) {
            // 同时移除升级前的单通知状态。
            prefs.edit().clear().putString("sessions", json).apply()
        }
    }

    fun isCurrent(context: Context, event: String, tag: String?, now: Long): Boolean {
        if (tag == null) return false
        return all(context).any { it.event == event && it.tag == tag && it.window.isVisible(now) }
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }
}
