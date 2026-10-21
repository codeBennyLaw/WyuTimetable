package cn.wyu.timetable.reminder

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 闹钟只负责边界和恢复；显示期间由进程内逐秒任务更新通知。 */
class LiveTickReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        recoveryAt = 0L
        LiveNotificationManager.refresh(context)
    }

    companion object {
        private const val BOUNDARY = 9101
        private const val RECOVERY = 9103
        private const val RECOVERY_INTERVAL_MS = 30_000L
        @Volatile private var recoveryAt = 0L

        private fun pending(context: Context, code: Int, flags: Int) = PendingIntent.getBroadcast(
            context, code, Intent(context, LiveTickReceiver::class.java),
            flags or PendingIntent.FLAG_IMMUTABLE
        )

        fun scheduleNext(context: Context, window: LiveNotificationWindow.Window, transitionAt: Long = window.closesAt) {
            val now = System.currentTimeMillis()
            if (now < window.opensAt) {
                scheduleAt(context, window.opensAt)
                cancelRecovery(context)
            } else if (now < window.closesAt) {
                scheduleAt(context, transitionAt.coerceAtLeast(now + 1))
                LiveCountdownTicker.start(context)
                // 非空闲唤醒只用于进程意外退出后的恢复，不消耗 Doze 边界闹钟配额。
                val nextRecovery = now + RECOVERY_INTERVAL_MS
                if (nextRecovery < minOf(window.closesAt, transitionAt)) {
                    if (recoveryAt <= now) pending(context, RECOVERY, PendingIntent.FLAG_UPDATE_CURRENT)?.let {
                        Alarms.setRecovery(context, nextRecovery, it)
                        recoveryAt = nextRecovery
                    }
                } else cancelRecovery(context)
            } else {
                cancelRecovery(context)
                LiveCountdownTicker.start(context)
                scheduleAt(context, now + 1L)
            }
        }

        fun scheduleAt(context: Context, atMillis: Long) {
            pending(context, BOUNDARY, PendingIntent.FLAG_UPDATE_CURRENT)?.let {
                Alarms.setExact(context, atMillis, it)
            }
        }

        private fun cancelRecovery(context: Context) {
            recoveryAt = 0L
            cancelPending(context, RECOVERY)
        }

        private fun cancelPending(context: Context, code: Int) {
            pending(context, code, PendingIntent.FLAG_NO_CREATE)?.let { Alarms.cancel(context, it); it.cancel() }
        }

        fun cancel(context: Context) {
            LiveCountdownTicker.stop()
            cancelPending(context, BOUNDARY)
            cancelRecovery(context)
        }
    }
}
