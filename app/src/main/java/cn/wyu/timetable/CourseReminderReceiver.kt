package cn.wyu.timetable

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.app.PendingIntent
import androidx.core.app.NotificationCompat

class CourseReminderReceiver : BroadcastReceiver() {
    companion object { internal const val CHANNEL = "course_reminder" }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.getStringExtra(ReminderScheduler.EXTRA_OWNER) != AppCore.session.activeOwner) return
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "上课提醒", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val course = intent.getStringExtra(ReminderScheduler.EXTRA_COURSE) ?: "课程"
        val location = intent.getStringExtra(ReminderScheduler.EXTRA_LOCATION).orEmpty()
        val openApp = PendingIntent.getActivity(context, course.hashCode(), MainActivityLaunch.intent(context), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("即将上课：$course")
            .setContentText(location.ifBlank { "请准备上课" })
            .setContentIntent(openApp).setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT).build()
        manager.notify(CHANNEL, course.hashCode(), notification)
    }
}
