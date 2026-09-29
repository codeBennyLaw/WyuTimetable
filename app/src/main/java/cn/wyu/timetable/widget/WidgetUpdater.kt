package cn.wyu.timetable.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import cn.wyu.timetable.reminder.Alarms
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** 负责事件刷新和跨日刷新。 */
object WidgetUpdater {
    private const val MIDNIGHT_REQUEST = 9201

    fun updateAll(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        val weekIds = manager.getAppWidgetIds(ComponentName(context, WeekWidgetProvider::class.java))
        if (weekIds.isNotEmpty()) WeekWidgetProvider().onUpdate(context, manager, weekIds)
        val upcomingIds = manager.getAppWidgetIds(ComponentName(context, UpcomingWidgetProvider::class.java))
        if (upcomingIds.isNotEmpty()) UpcomingWidgetProvider().onUpdate(context, manager, upcomingIds)
    }

    fun scheduleMidnight(context: Context) {
        val zone = ZoneId.of("Asia/Shanghai")
        val midnight = LocalDate.now(zone).plusDays(1).atStartOfDay(zone)
        val trigger = ZonedDateTime.from(midnight).toInstant().toEpochMilli()
        val pending = PendingIntent.getBroadcast(
            context, MIDNIGHT_REQUEST, Intent(context, MidnightWidgetReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        Alarms.setExact(context, trigger, pending)
    }
}

class MidnightWidgetReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        WidgetUpdater.updateAll(context)
        WidgetUpdater.scheduleMidnight(context)
    }
}
