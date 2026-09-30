package cn.wyu.timetable.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build

/** 设置精确闹钟，权限不足时自动降级。 */
object Alarms {
    fun setExact(context: Context, triggerAtMillis: Long, pending: PendingIntent) {
        val alarm = context.getSystemService(AlarmManager::class.java) ?: return
        val canExact = Build.VERSION.SDK_INT < 31 || alarm.canScheduleExactAlarms()
        runCatching {
            when {
                !canExact -> alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pending)
                Build.VERSION.SDK_INT >= 23 ->
                    alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pending)
                else -> alarm.setExact(AlarmManager.RTC_WAKEUP, triggerAtMillis, pending)
            }
        }.onFailure {
            runCatching { alarm.set(AlarmManager.RTC_WAKEUP, triggerAtMillis, pending) }
        }
    }

    /** 进度刷新不占用 Doze 下精确唤醒的限额，边界仍使用 setExactAndAllowWhileIdle。 */
    fun setProgress(context: Context, triggerAtMillis: Long, pending: PendingIntent) {
        val alarm = context.getSystemService(AlarmManager::class.java) ?: return
        runCatching { alarm.setExact(AlarmManager.RTC_WAKEUP, triggerAtMillis, pending) }
            .onFailure { runCatching { alarm.set(AlarmManager.RTC_WAKEUP, triggerAtMillis, pending) } }
    }

    fun cancel(context: Context, pending: PendingIntent) {
        val alarm = context.getSystemService(AlarmManager::class.java) ?: return
        runCatching { alarm.cancel(pending) }
    }
}
