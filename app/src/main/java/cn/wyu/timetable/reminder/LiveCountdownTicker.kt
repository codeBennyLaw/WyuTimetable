package cn.wyu.timetable.reminder

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log

/** 显示期间用进程内任务对齐整秒，不经 AlarmManager 的最小提前量。 */
internal object LiveCountdownTicker {
    private val handler by lazy { Handler(HandlerThread("live-countdown").apply { start() }.looper) }
    private var token: Any? = null

    @Synchronized fun start(context: Context) {
        if (token != null) return
        val generation = Any()
        token = generation
        schedule(context.applicationContext, generation)
    }

    @Synchronized fun stop() {
        val previous = token ?: return
        token = null
        handler.removeCallbacksAndMessages(previous)
    }

    @Synchronized private fun schedule(context: Context, generation: Any) {
        if (token !== generation) return
        val delay = 1_000L - System.currentTimeMillis() % 1_000L
        handler.postAtTime({
            // 在同一管理锁内确认代次，取消之后排队中的旧任务不能把通知重新发布。
            synchronized(LiveNotificationManager) {
                val current = synchronized(this) { token === generation }
                if (!current) return@postAtTime
                runCatching { LiveNotificationManager.refresh(context) }
                    .onFailure { Log.e("WyuLiveUpdate", "倒计时刷新失败", it) }
            }
            schedule(context, generation)
        }, generation, SystemClock.uptimeMillis() + delay)
    }
}
