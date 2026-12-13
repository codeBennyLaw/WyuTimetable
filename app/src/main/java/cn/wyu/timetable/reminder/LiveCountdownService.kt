package cn.wyu.timetable.reminder

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat

/** 只在实际显示倒计时时维持后台执行，复用其中一条通知，不添加额外通知。 */
class LiveCountdownService : Service() {
    private var foregroundId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        synchronized(Companion) {
            instance = this
            requested = false
            // 启动请求和通知取消可以交错；先兑现该次启动请求的前台契约，再撤销通知。
            val launch = intent?.let { request ->
                IntentCompat.getParcelableExtra(request, "notification", Notification::class.java)?.let {
                    request.getIntExtra("notificationId", 0) to it
                }
            }
            if (foregroundId == 0) (desired ?: launch)?.let {
                applyNotification(it)
                if (foregroundId == 0) return START_NOT_STICKY
            }
            applyNotification(desired)
        }
        return START_NOT_STICKY
    }

    private fun applyNotification(next: Pair<Int, Notification>?) {
        if (next?.first == foregroundId) return
        if (foregroundId != 0) {
            // 只有原通知已经退出有效集合才交接，明确移除其独立 ID。
            // DETACH 会把系统尚未展示的前台通知补发，造成取消后旧通知复活。
            stopForeground(STOP_FOREGROUND_REMOVE)
            foregroundId = 0
        }
        if (next == null) {
            if (instance === this) instance = null
            stopSelf()
            return
        }
        try {
            promote(next)
        } catch (error: SecurityException) {
            promotionFailed(error)
        } catch (error: IllegalStateException) {
            promotionFailed(error)
        }
    }

    private fun promotionFailed(error: RuntimeException) {
        Log.w("WyuLiveUpdate", "当前不能维持倒计时前台任务", error)
        retryAt = SystemClock.elapsedRealtime() + 5_000L
        if (instance === this) instance = null
        stopSelf()
    }

    private fun promote(next: Pair<Int, Notification>) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(next.first, next.second, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else if (Build.VERSION.SDK_INT >= 29) {
            startForeground(next.first, next.second, 0)
        } else startForeground(next.first, next.second)
        foregroundId = next.first
    }

    override fun onDestroy() {
        synchronized(Companion) {
            if (instance === this) instance = null
            requested = false
        }
        super.onDestroy()
    }

    companion object {
        private var instance: LiveCountdownService? = null
        private var desired: Pair<Int, Notification>? = null
        private var requested = false
        private var retryAt = 0L

        @Synchronized internal fun reconcile(context: Context, notifications: List<Pair<Int, Notification>>) {
            val previousId = instance?.foregroundId ?: desired?.first
            desired = notifications.firstOrNull { it.first == previousId } ?: notifications.firstOrNull()
            val service = instance
            val next = desired
            if (service != null) {
                service.applyNotification(next)
            } else if (next != null && !requested && SystemClock.elapsedRealtime() >= retryAt) {
                requested = true
                runCatching {
                    ContextCompat.startForegroundService(context.applicationContext,
                        Intent(context, LiveCountdownService::class.java)
                            .putExtra("notificationId", next.first).putExtra("notification", next.second))
                }.onFailure {
                    requested = false
                    retryAt = SystemClock.elapsedRealtime() + 5_000L
                    // 后台启动被系统拒绝时保留当前通知、进程内刷新和边界恢复。
                    Log.w("WyuLiveUpdate", "当前不能启动倒计时前台任务", it)
                }
            }
        }
    }
}
