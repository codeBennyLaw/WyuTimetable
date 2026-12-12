package cn.wyu.timetable

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import cn.wyu.timetable.reminder.LiveNotificationManager
import cn.wyu.timetable.widget.WidgetUpdater
import cn.wyu.timetable.concurrent.AppExecutors

/** 重启或时间变化后重建提醒、通知和组件。 */
class ReminderRebootReceiver : BroadcastReceiver() {
    companion object {
        private val executor = AppExecutors.single("reminder-rebuild")
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != android.app.AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED &&
            intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            intent.action != ReminderScheduler.ACTION_RENEW &&
            intent.action != Intent.ACTION_TIMEZONE_CHANGED &&
            intent.action != Intent.ACTION_TIME_CHANGED
        ) return
        val app = context.applicationContext
        val pending = goAsync()
        executor.execute {
            try {
                AppCore.init(app)
                ReminderScheduler.rebuildFromLocalData(app, force = intent.action != ReminderScheduler.ACTION_RENEW)
                LiveNotificationManager.refresh(app)
                WidgetUpdater.updateAll(app)
            } catch (error: Exception) {
                Log.w("WyuTimetable", "提醒重建失败", error)
            } finally {
                pending?.finish()
            }
        }
    }
}
