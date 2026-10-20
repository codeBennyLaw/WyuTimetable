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
        private const val PROGRESS_STEP_MS = 1_000L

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
                // Live Update 的进度值不会自行变化；每秒刷新一次通知，保证进度条与时间同步。
                val nextProgress = now + PROGRESS_STEP_MS
                if (nextProgress < minOf(window.closesAt, transitionAt)) {
                    pending(context, PROGRESS, PendingIntent.FLAG_UPDATE_CURRENT)?.let {
                        Alarms.setProgress(context, nextProgress, it)
                    }
                } else cancelProgress(context)
            } else {
                cancelProgress(context)
                scheduleAt(context, now + 1L)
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
