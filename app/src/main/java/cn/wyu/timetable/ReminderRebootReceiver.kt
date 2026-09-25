package cn.wyu.timetable

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import cn.wyu.timetable.reminder.LiveNotificationManager
import cn.wyu.timetable.widget.WidgetUpdater

/** 重启或时间变化后重建提醒、通知和组件。 */
class ReminderRebootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_TIMEZONE_CHANGED &&
            intent.action != Intent.ACTION_TIME_CHANGED
        ) return
        AppCore.init(context)
        val prefs = AppCore.prefs
        val courses = AppCore.courses.displayedDatedCourses().map { it.toCourse() }
        if (prefs.reminderEnabled) ReminderScheduler.scheduleAll(context, courses, prefs.reminderMinutes)
        else ReminderScheduler.cancelAll(context, AppCore.courses.allDatedCourses().map { it.toCourse() })
        LiveNotificationManager.refresh(context)
        WidgetUpdater.updateAll(context)
        WidgetUpdater.scheduleMidnight(context)
    }
}
