package cn.wyu.timetable

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat

class ExamReminderReceiver : BroadcastReceiver() {
    companion object { internal const val CHANNEL = "exam_reminder" }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.getStringExtra(ReminderScheduler.EXTRA_OWNER) != AppCore.session.activeOwner) return
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "考试提醒", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val name = intent.getStringExtra(ReminderScheduler.EXTRA_EXAM) ?: "考试"
        val time = intent.getStringExtra(ReminderScheduler.EXTRA_EXAM_TIME).orEmpty()
        val location = intent.getStringExtra(ReminderScheduler.EXTRA_LOCATION).orEmpty()
        val seat = intent.getStringExtra(ReminderScheduler.EXTRA_SEAT).orEmpty()
        val details = listOf(time, location, seat.takeIf { it.isNotBlank() }?.let { "座位 $it" })
            .filterNotNull().filter { it.isNotBlank() }.joinToString(" · ")
        val openApp = PendingIntent.getActivity(context, name.hashCode(), MainActivityLaunch.intent(context),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("即将考试：$name")
            .setContentText(details.ifBlank { "请准备考试" })
            .setContentIntent(openApp).setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT).build()
        manager.notify(CHANNEL, name.hashCode(), notification)
    }
}
