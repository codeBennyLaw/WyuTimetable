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
    /** 顶部和空状态可打开应用，列表项使用可填充的 PendingIntent 模板。 */
    fun openApp(context: Context, forCollection: Boolean = false): PendingIntent {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (forCollection && android.os.Build.VERSION.SDK_INT >= 31) {
            PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_IMMUTABLE
        }
        return PendingIntent.getActivity(
            context, if (forCollection) 9203 else 9202,
            Intent(context, cn.wyu.timetable.MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }, flags
        )
    }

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
