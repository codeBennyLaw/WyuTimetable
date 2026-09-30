package cn.wyu.timetable.reminder

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 边界闹钟负责准点切换，进度闹钟只更新正在显示的通知。 */
class LiveTickReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        LiveNotificationManager.refresh(context)
    }

    companion object {
        private const val BOUNDARY = 9101
        private const val PROGRESS = 9103

        private fun pending(context: Context, code: Int, flags: Int) = PendingIntent.getBroadcast(
            context, code, Intent(context, LiveTickReceiver::class.java),
            flags or PendingIntent.FLAG_IMMUTABLE
        )

        fun scheduleNext(context: Context, window: LiveNotificationWindow.Window, transitionAt: Long = window.closesAt) {
            val now = System.currentTimeMillis()
            if (now < window.opensAt) {
                scheduleAt(context, window.opensAt)
                cancelProgress(context)
            } else if (now < window.closesAt) {
                scheduleAt(context, transitionAt.coerceAtLeast(now + 1))
                // 系统倒计时自行走秒，进度不必每分钟唤醒一次设备。
                val nextProgress = now + 5 * 60_000L
                if (nextProgress < minOf(window.closesAt, transitionAt)) {
                    pending(context, PROGRESS, PendingIntent.FLAG_UPDATE_CURRENT)?.let {
                        Alarms.setProgress(context, nextProgress, it)
                    }
                } else cancelProgress(context)
            }
        }

        fun scheduleAt(context: Context, atMillis: Long) {
            pending(context, BOUNDARY, PendingIntent.FLAG_UPDATE_CURRENT)?.let {
                Alarms.setExact(context, atMillis, it)
            }
        }

        private fun cancelProgress(context: Context) = cancelPending(context, PROGRESS)

        private fun cancelPending(context: Context, code: Int) {
            pending(context, code, PendingIntent.FLAG_NO_CREATE)?.let { Alarms.cancel(context, it); it.cancel() }
        }

        fun cancel(context: Context) {
            cancelPending(context, BOUNDARY)
            cancelPending(context, PROGRESS)
        }
    }
}
