package cn.wyu.timetable.reminder

import android.content.Context
import android.app.Notification
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** 同一窗口的进度更新复用标识；换窗口或重新显示时使用新的系统通知键。 */
internal object LiveNotificationSession {
    private const val PREFS = "active_course_live_session"
    private const val LEGACY_ID = 9001
    private const val FIRST_ID = 40_000
    private const val TAG_PREFIX = "course-live:"
    const val EXTRA_SESSION = "cn.wyu.timetable.LIVE_SESSION"

    data class Session(val identity: String, val event: String, val tag: String, val notificationId: Int,
        val window: LiveNotificationWindow.Window, val systemTag: String? = null)

    fun owns(tag: String?, id: Int, notification: Notification): Boolean =
        (id == LEGACY_ID && tag == null) ||
            (tag?.startsWith(TAG_PREFIX) == true && (id == LEGACY_ID || id >= FIRST_ID)) ||
            (tag == null && id >= FIRST_ID && notification.extras.getString(EXTRA_SESSION)?.startsWith(TAG_PREFIX) == true)

    fun all(context: Context): List<Session> {
        val json = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("sessions", null)
            ?: return emptyList()
        return runCatching {
            val rows = JSONArray(json)
            List(rows.length()) { index ->
                val row = rows.getJSONObject(index)
                Session(row.getString("identity"), row.getString("event"), row.getString("tag"), row.optInt("id", LEGACY_ID),
                    LiveNotificationWindow.Window(row.getLong("opens"), row.getLong("closes")),
                    if (row.optBoolean("untagged")) null else row.getString("tag"))
            }
        }.getOrDefault(emptyList())
    }

    fun prepare(context: Context, previous: List<Session>, identity: String, event: String,
        window: LiveNotificationWindow.Window): Session =
        previous.firstOrNull {
            it.identity == identity && it.event == event && it.window == window &&
                it.notificationId >= FIRST_ID && it.systemTag == null
        } ?: Session(identity, event, "$TAG_PREFIX${UUID.randomUUID()}", allocateId(context), window)

    private fun allocateId(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val used = all(context).map { it.notificationId }.toSet()
        fun next(id: Int) = if (id == Int.MAX_VALUE) FIRST_ID else id + 1
        var id = prefs.getInt("next_id", FIRST_ID).coerceAtLeast(FIRST_ID)
        while (id in used) id = next(id)
        // 先落盘再发布；进程重启、清空通知或切换阶段后均不复用旧超时对应的 ID。
        check(prefs.edit().putInt("next_id", next(id)).commit()) { "无法保存实时通知编号" }
        return id
    }

    fun replace(context: Context, sessions: List<Session>) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val rows = JSONArray()
        sessions.forEach { session -> rows.put(JSONObject().apply {
            put("identity", session.identity); put("event", session.event); put("tag", session.tag)
            put("id", session.notificationId)
            put("untagged", session.systemTag == null)
            put("opens", session.window.opensAt); put("closes", session.window.closesAt)
        }) }
        val json = rows.toString()
        if (prefs.getString("sessions", null) != json) {
            // 同时移除升级前的单通知状态。
            prefs.edit().remove("identity").remove("tag").remove("opens").remove("closes")
                .putString("sessions", json).apply()
        }
    }

    fun isCurrent(context: Context, event: String, tag: String?, now: Long): Boolean {
        if (tag == null) return false
        return all(context).any { it.event == event && it.tag == tag && it.window.isVisible(now) }
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove("sessions").remove("identity").remove("tag").remove("opens").remove("closes").apply()
    }
}
