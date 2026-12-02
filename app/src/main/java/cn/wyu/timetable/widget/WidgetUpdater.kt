package cn.wyu.timetable.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import cn.wyu.timetable.reminder.Alarms
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.data.AgendaEvent
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** 负责事件刷新和跨日刷新。 */
object WidgetUpdater {
    private val receiverExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private const val MIDNIGHT_REQUEST = 9201
    private const val EVENT_REQUEST = 9204
    const val EXTRA_AGENDA_DATE = "cn.wyu.timetable.extra.AGENDA_DATE"
    /** 顶部和空状态可打开应用，列表项使用可填充的 PendingIntent 模板。 */
    fun openApp(context: Context, forCollection: Boolean = false, agendaDate: String? = null): PendingIntent {
        val mutability = when {
            !forCollection -> PendingIntent.FLAG_IMMUTABLE
            android.os.Build.VERSION.SDK_INT >= 31 -> PendingIntent.FLAG_MUTABLE
            else -> 0 // API 26–30 使用默认可填入模式。
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or mutability
        return PendingIntent.getActivity(
            context, if (forCollection) 9203 else 9202,
            Intent(context, cn.wyu.timetable.MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                agendaDate?.let {
                    putExtra(EXTRA_AGENDA_DATE, it)
                    data = android.net.Uri.parse("wyutimetable://agenda/$it")
                }
            }, flags
        )
    }

    @Synchronized fun updateAll(context: Context) {
        val theme = WidgetTheme.resolve(context)
        val manager = AppWidgetManager.getInstance(context)
        val weekIds = manager.getAppWidgetIds(ComponentName(context, WeekWidgetProvider::class.java))
        if (weekIds.isNotEmpty()) WeekWidgetProvider().update(context, manager, weekIds, theme)
        val upcomingIds = manager.getAppWidgetIds(ComponentName(context, UpcomingWidgetProvider::class.java))
        if (upcomingIds.isNotEmpty()) UpcomingWidgetProvider().update(context, manager, upcomingIds, theme)
        if (weekIds.isNotEmpty() || upcomingIds.isNotEmpty()) scheduleMidnight(context)
        scheduleExamBoundary(context)
    }

    fun scheduleExamBoundary(context: Context) {
        val pending = PendingIntent.getBroadcast(context, EVENT_REQUEST,
            Intent(context, ExamWidgetReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        Alarms.cancel(context, pending)
        AppCore.init(context)
        val now = System.currentTimeMillis()
        val next = (AppCore.courses.displayedDatedCourses().mapNotNull(AgendaEvent::from) +
            AppCore.exams.all().mapNotNull(AgendaEvent::from) +
            AppCore.agendaTasks.all().mapNotNull(AgendaEvent::from))
            .flatMap { listOf(it.start, it.end) }.filter { it > now }.minOrNull() ?: return
        Alarms.setExact(context, next, pending)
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

    /** 广播返回后仍完成组件写入；先续约次日闹钟，避免某次刷新失败后永久停更。 */
    internal fun refreshFromBroadcast(context: Context, pending: BroadcastReceiver.PendingResult?) {
        val app = context.applicationContext
        receiverExecutor.execute {
            try {
                scheduleMidnight(app)
                updateAll(app)
            } catch (error: Exception) {
                Log.w("WyuTimetable", "Widget refresh failed", error)
            } finally {
                pending?.finish()
            }
        }
    }
}

class MidnightWidgetReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        WidgetUpdater.refreshFromBroadcast(context, goAsync())
    }
}

class ExamWidgetReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        WidgetUpdater.refreshFromBroadcast(context, goAsync())
    }
}
