package cn.wyu.timetable

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import cn.wyu.timetable.reminder.LiveNotificationManager
import cn.wyu.timetable.widget.WidgetUpdater
import java.util.concurrent.Executors

/** 重启或时间变化后重建提醒、通知和组件。 */
class ReminderRebootReceiver : BroadcastReceiver() {
    companion object {
        private val executor = Executors.newSingleThreadExecutor()
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == android.app.AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED &&
            android.os.Build.VERSION.SDK_INT >= 31 &&
            !context.getSystemService(android.app.AlarmManager::class.java).canScheduleExactAlarms()) return
        if (intent.action != android.app.AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED &&
            intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_TIMEZONE_CHANGED &&
            intent.action != Intent.ACTION_TIME_CHANGED
        ) return
        val app = context.applicationContext
        val pending = goAsync()
        executor.execute {
            try {
                AppCore.init(app)
                ReminderScheduler.rebuildFromLocalData(app, force = true)
                LiveNotificationManager.refresh(app)
                WidgetUpdater.updateAll(app)
                WidgetUpdater.scheduleMidnight(app)
            } catch (error: Exception) {
                Log.w("WyuTimetable", "提醒重建失败", error)
            } finally {
                pending?.finish()
            }
        }
    }
}
