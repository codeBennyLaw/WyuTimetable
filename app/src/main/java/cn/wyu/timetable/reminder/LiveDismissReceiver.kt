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
        val now = System.currentTimeMillis()
        // 系统超时也可能发送 deleteIntent；过期或旧窗口的回调不是当前窗口的手动划掉。
        if (start <= 0L || end <= now ||
            !LiveNotificationSession.isCurrent(context, intent.getStringExtra(EXTRA_SESSION), now)) return@synchronized
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val until = when {
            now < start -> start // 课前划掉不应屏蔽开课后的下课提醒。
            prefs.getBoolean(retriedKey(start), false) -> end
            else -> minOf(end, now + RETRY_DELAY_MS)
        }
        saveDismissal(prefs, start, until, migrated = now >= start)
        // 不依赖应用重新打开；与课程边界使用同一个闹钟，由 refresh 统一安排下一次检查。
        LiveTickReceiver.scheduleAt(context, until)
    }

    companion object {
        private const val PREFS = "dismissed_course_live_updates"
        private const val RETRY_DELAY_MS = 2 * 60_000L
        const val EXTRA_START = "course_start"
        const val EXTRA_UNTIL = "course_end"
        const val EXTRA_SESSION = "live_session"

        private fun retriedKey(start: Long) = "retried:$start"
        private fun migratedKey(start: Long) = "migrated:$start"

        /** 返回静默截止时间；旧版“屏蔽到下课”的记录也会一次性缩短。 */
        fun dismissedUntil(context: Context, start: Long, now: Long): Long? {
            if (start <= 0L) return null
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            var until = prefs.getLong(start.toString(), 0L)
            if (until == 0L) return null
            if (until <= now) {
                saveDismissal(
                    prefs, start, until = null,
                    retried = until > start && !prefs.getBoolean(retriedKey(start), false)
                )
                return null
            }
            // 升级前的课中屏蔽是直至下课；避免它继续要求手动点“恢复”。
            if (start <= now && !prefs.getBoolean(migratedKey(start), false)) {
                until = minOf(until, now + RETRY_DELAY_MS)
                saveDismissal(prefs, start, until, migrated = true)
            }
            return until
        }

        private fun saveDismissal(
            prefs: SharedPreferences,
            start: Long,
            until: Long? = null,
            retried: Boolean = false,
            migrated: Boolean = false
        ) {
            prefs.edit().apply {
                if (until == null) remove(start.toString()) else putLong(start.toString(), until)
                if (retried) putBoolean(retriedKey(start), true)
                if (migrated) putBoolean(migratedKey(start), true)
            }.apply()
        }

        fun restore(context: Context) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        }
    }
}
