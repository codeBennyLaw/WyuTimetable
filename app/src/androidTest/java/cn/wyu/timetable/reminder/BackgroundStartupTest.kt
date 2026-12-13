package cn.wyu.timetable.reminder

import android.app.ActivityManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.widget.FrameLayout
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.R
import cn.wyu.timetable.ui.MorePage
import cn.wyu.timetable.update.UpdateDownloadService
import cn.wyu.timetable.widget.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit.SECONDS

@RunWith(AndroidJUnit4::class)
class BackgroundStartupTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test fun recordsCanRunAgainAfterTheMorePageIsTemporarilyReattached() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var more: MorePage
            lateinit var host: FrameLayout
            lateinit var executor: ExecutorService
            try {
                scenario.onActivity { activity ->
                    host = FrameLayout(activity)
                    activity.addContentView(host, android.view.ViewGroup.LayoutParams(-1, -1))
                    more = MorePage(activity)
                    host.addView(more, FrameLayout.LayoutParams(-1, -1))
                    more.restoreState(Bundle().apply { putString("moreTab", "CREDITS") })
                    more.onHostResume()
                    @Suppress("UNCHECKED_CAST")
                    val pools = MorePage::class.java.getDeclaredField("recordExecutors").apply { isAccessible = true }
                        .get(more) as Map<*, ExecutorService>
                    executor = pools.values.single()
                    host.removeView(more); host.addView(more)
                    more.onHostResume()
                }
                assertFalse(executor.isShutdown)
                assertEquals(42, executor.submit<Int> { 42 }.get(5, SECONDS))
            } finally {
                scenario.onActivity { more.dispose(); host.removeAllViews() }
            }
            assertTrue(executor.isShutdown)
        }
    }

    @Test fun removingAllWidgetsCancelsBothPendingAlarmEntrypoints() {
        val manager = AppWidgetManager.getInstance(context)
        assumeTrue(listOf(WeekWidgetProvider::class.java, UpcomingWidgetProvider::class.java).all {
            manager.getAppWidgetIds(ComponentName(context, it)).isEmpty()
        })
        val entries = listOf(9201 to MidnightWidgetReceiver::class.java, 9204 to ExamWidgetReceiver::class.java)
        for ((id, receiver) in entries) {
            val pending = PendingIntent.getBroadcast(context, id, Intent(context, receiver),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            Alarms.setRecovery(context, System.currentTimeMillis() + 86_400_000, pending)
        }
        WidgetUpdater.updateAll(context)
        WidgetUpdater.scheduleMidnight(context)
        WidgetUpdater.scheduleExamBoundary(context)
        for ((id, receiver) in entries) assertNull(PendingIntent.getBroadcast(context, id, Intent(context, receiver),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE))
    }

    @Test fun cancelledLiveStartupAndObsoleteDownloadLeaveNoForegroundService() {
        val notificationId = 29931
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                LiveNotificationManager.ensureChannel(activity)
                val notification = NotificationCompat.Builder(activity, LiveNotificationManager.CHANNEL)
                    .setSmallIcon(R.drawable.ic_notification).setContentTitle("启动取消测试").setOngoing(true).build()
                // 同一主线程回合发起与撤销，服务 onStartCommand 此时尚未分发。
                LiveCountdownService.reconcile(activity, listOf(notificationId to notification))
                LiveCountdownService.reconcile(activity, emptyList())
                ContextCompat.startForegroundService(activity, Intent(activity, UpdateDownloadService::class.java)
                    .putExtra("task", -1L).putExtra("update", "invalid-fixture"))
            }
            Thread.sleep(6_000)
            instrumentation.waitForIdleSync()
            val notifications = context.getSystemService(NotificationManager::class.java).activeNotifications
            assertFalse(notifications.any { it.id == notificationId || it.id == UpdateDownloadService.NOTIFICATION_ID })
            @Suppress("DEPRECATION")
            val services = context.getSystemService(ActivityManager::class.java).getRunningServices(100)
            assertFalse(services.any { it.service.className in setOf(
                LiveCountdownService::class.java.name, UpdateDownloadService::class.java.name) })
        }
    }
}
