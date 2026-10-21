package cn.wyu.timetable.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences

/** 划掉课中提醒后短暂静默一次，再自动恢复；再次划掉则尊重本节课的选择。 */
class LiveDismissReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = synchronized(LiveNotificationManager) {
        val start = intent.getLongExtra(EXTRA_START, 0L)
        val end = intent.getLongExtra(EXTRA_UNTIL, 0L)
        val event = intent.getStringExtra(EXTRA_EVENT) ?: return@synchronized
        val now = System.currentTimeMillis()
        // 系统超时也可能发送 deleteIntent；过期或旧窗口的回调不是当前窗口的手动划掉。
        if (start <= 0L || end <= now ||
            !LiveNotificationSession.isCurrent(context, event, intent.getStringExtra(EXTRA_SESSION), now)) return@synchronized
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val until = when {
            now < start -> start // 课前划掉不应屏蔽开课后的下课提醒。
            prefs.getBoolean(retriedKey(event), false) -> end
            else -> minOf(end, now + RETRY_DELAY_MS)
        }
        saveDismissal(prefs, event, until)
        // 重算所有倒计时的最早边界，避免本条静默覆盖另一条即将开始的闹钟。
        LiveNotificationManager.refresh(context)
    }

    companion object {
        private const val PREFS = "dismissed_course_live_updates"
        private const val RETRY_DELAY_MS = 2 * 60_000L
        const val EXTRA_START = "course_start"
        const val EXTRA_UNTIL = "course_end"
        const val EXTRA_SESSION = "live_session"
        const val EXTRA_EVENT = "live_event"

        private fun retriedKey(event: String) = "retried:$event"

        /** 静默归属具体课程或考试，同一开始时间的不同事项互不影响。 */
        fun dismissedUntil(context: Context, event: String, start: Long, now: Long): Long? {
            if (start <= 0L) return null
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            // 旧记录仅按开始时间保存，无法准确归属具体事项；升级后一次性清理。
            listOf(start, start + 1L).filter { prefs.contains(it.toString()) }.forEach { legacy ->
                prefs.edit().remove(legacy.toString()).remove("retried:$legacy")
                    .remove("migrated:$legacy").remove("session:$legacy").apply()
            }
            val until = prefs.getLong(event, 0L)
            if (until == 0L) return null
            if (until <= now) {
                saveDismissal(
                    prefs, event, until = null,
                    retried = until > start && !prefs.getBoolean(retriedKey(event), false)
                )
                return null
            }
            return until
        }

        private fun saveDismissal(
            prefs: SharedPreferences,
            event: String,
            until: Long? = null,
            retried: Boolean = false
        ) {
            prefs.edit().apply {
                if (until == null) remove(event) else putLong(event, until)
                if (retried) putBoolean(retriedKey(event), true)
            }.apply()
        }

        fun restore(context: Context) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        }
    }
}
