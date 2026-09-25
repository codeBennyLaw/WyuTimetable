package cn.wyu.timetable.reminder

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 连续调度提醒，保持倒计时通知刷新。 */
class LiveTickReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        LiveNotificationManager.refresh(context)
    }

    companion object {
        private const val REQUEST_CODE = 9101

        fun scheduleNext(context: Context, window: LiveNotificationWindow.Window) {
            val now = System.currentTimeMillis()
        // 越过关闭边界时立即选择下一课程；显示期间每秒刷新进度。
            val next = if (now >= window.opensAt && now < window.closesAt) {
                now + 1_000L
            } else window.nextTickAt(now) ?: now
            val pending = PendingIntent.getBroadcast(
                context, REQUEST_CODE, Intent(context, LiveTickReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            Alarms.setExact(context, next, pending)
        }

        fun cancel(context: Context) {
            PendingIntent.getBroadcast(
                context, REQUEST_CODE, Intent(context, LiveTickReceiver::class.java),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )?.let { Alarms.cancel(context, it); it.cancel() }
        }
    }
}
