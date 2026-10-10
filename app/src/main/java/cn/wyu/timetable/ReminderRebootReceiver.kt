package cn.wyu.timetable

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import cn.wyu.timetable.reminder.LiveNotificationManager
import cn.wyu.timetable.widget.WidgetUpdater

/** 重启或时间变化后重建提醒、通知和组件。 */
class ReminderRebootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == android.app.AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED &&
            android.os.Build.VERSION.SDK_INT >= 31 &&
            !context.getSystemService(android.app.AlarmManager::class.java).canScheduleExactAlarms()) return
        if (intent.action != android.app.AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED &&
            intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_TIMEZONE_CHANGED &&
            intent.action != Intent.ACTION_TIME_CHANGED
        ) return
        AppCore.init(context)
        val prefs = AppCore.prefs
        val courses = AppCore.courses.displayedDatedCourses().map { it.toCourse() }
        val exams = AppCore.exams.all()
        if (prefs.reminderEnabled) ReminderScheduler.scheduleAll(context, courses, prefs.reminderMinutes)
        else ReminderScheduler.cancelAll(context, AppCore.courses.allDatedCourses().map { it.toCourse() })
        if (prefs.examReminderEnabled) ReminderScheduler.scheduleExams(context, exams, prefs.examReminderMinutes)
        else ReminderScheduler.cancelExams(context, exams)
        LiveNotificationManager.refresh(context)
        WidgetUpdater.updateAll(context)
        WidgetUpdater.scheduleMidnight(context)
    }
}
