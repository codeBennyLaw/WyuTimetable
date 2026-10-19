package cn.wyu.timetable.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.res.Configuration
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.R
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.TimetableApplication
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class WidgetCalendarRefreshTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val manager get() = AppWidgetManager.getInstance(context)
    private lateinit var host: AppWidgetHost
    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var container: FrameLayout
    private lateinit var activity: MainActivity
    private val saved = mutableMapOf<String, String>()
    private val views = mutableListOf<Pair<Int, AppWidgetHostView>>()
    private fun main(work: () -> Unit) = instrumentation.runOnMainSync(work)

    @Before fun setUp() {
        instrumentation.uiAutomation.adoptShellPermissionIdentity("android.permission.BIND_APPWIDGET")
        main {
            saved["themeMode"] = AppCore.prefs.themeMode
            listOf("examCheckedDate", "scheduleCheckedDate").forEach {
                saved[it] = AppCore.prefs.getString(it)
                AppCore.prefs.putString(it, LocalDate.now(ZoneId.of("Asia/Shanghai")).toString())
            }
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.onActivity { activity ->
            this.activity = activity
            // Android 会延后向后台组件宿主推送回调，使用实际可见的宿主验证投递。
            container = FrameLayout(activity)
            activity.addContentView(container, FrameLayout.LayoutParams(600, 700))
        }
        main {
            host = AppWidgetHost(context, (System.nanoTime() and 0x3fffffff).toInt())
            host.startListening()
            listOf(WeekWidgetProvider::class.java, UpcomingWidgetProvider::class.java).forEach { provider ->
                val id = host.allocateAppWidgetId()
                assertTrue(manager.bindAppWidgetIdIfAllowed(id, ComponentName(context, provider)))
                val info = manager.getAppWidgetInfo(id)
                assertEquals("组件需保留系统定期更新兜底", 1_800_000, info.updatePeriodMillis)
                val view = host.createView(container.context, id, info)
                container.addView(view, FrameLayout.LayoutParams(600, 300).apply { topMargin = views.size * 320 })
                views += id to view
            }
        }
    }

    @After fun tearDown() {
        if (::host.isInitialized) main { host.stopListening(); host.deleteHost() }
        if (::scenario.isInitialized) scenario.close()
        main { saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) } }
        main { TimetableApplication.applyTheme(AppCore.prefs.themeMode) }
        instrumentation.uiAutomation.dropShellPermissionIdentity()
    }

    private fun meta(view: AppWidgetHostView) = view.findViewById<TextView>(R.id.widget_meta)?.text?.toString()
    private fun midnightPending(flags: Int) = PendingIntent.getBroadcast(context, 9201,
        Intent(context, MidnightWidgetReceiver::class.java), flags or PendingIntent.FLAG_IMMUTABLE)

    @Test fun addingWidgetsArmsMidnightThroughTheProvider() {
        awaitInitialUpdate()
        listOf(WeekWidgetProvider(), UpcomingWidgetProvider()).forEach { provider ->
            midnightPending(PendingIntent.FLAG_NO_CREATE)?.cancel()
            assertNull(midnightPending(PendingIntent.FLAG_NO_CREATE))
            provider.onEnabled(context)
            assertNotNull(midnightPending(PendingIntent.FLAG_NO_CREATE))
        }
    }

    @Test fun midnightBroadcastRefreshesBothLiveWidgetHostsAndRearmsTheNextDay() {
        awaitInitialUpdate()
        main {
            views.forEach { (id, _) -> manager.updateAppWidget(id, RemoteViews(context.packageName, R.layout.widget_list).apply {
                setTextViewText(R.id.widget_meta, "昨日旧信息")
            }) }
        }
        await { views.all { meta(it.second) == "昨日旧信息" } }
        midnightPending(PendingIntent.FLAG_NO_CREATE)?.cancel()
        context.sendBroadcast(Intent(context, MidnightWidgetReceiver::class.java))
        await { views.all { meta(it.second)?.let { value -> value != "昨日旧信息" } == true } }
        val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
        main { assertEquals("${today.monthValue}.${today.dayOfMonth}", meta(views.first().second)) }
        assertNotNull(midnightPending(PendingIntent.FLAG_NO_CREATE))
    }

    @Test fun changingAppModeUpdatesBothExistingWidgetsAndReturningToSystemClearsFixedColors() {
        awaitInitialUpdate()
        for (mode in listOf("light", "dark", "light", "dark", "system")) {
            main {
                AppCore.prefs.themeMode = mode
                MainActivity::class.java.getDeclaredMethod("requestTheme", String::class.java)
                    .apply { isAccessible = true }.invoke(activity, mode)
            }
            val night = when (mode) {
                "dark" -> true
                "light" -> false
                else -> (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            }
            val config = Configuration(context.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                    if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            }
            val expected = context.createConfigurationContext(config).getColor(R.color.on_surface)
            await { views.all { it.second.findViewById<TextView>(R.id.widget_title)?.currentTextColor == expected } }
        }
    }

    private fun awaitInitialUpdate() {
        val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
        await { meta(views.first().second) == "${today.monthValue}.${today.dayOfMonth}" &&
            !meta(views.last().second).isNullOrBlank() }
    }

    private fun await(condition: () -> Boolean) {
        repeat(150) {
            var ready = false
            main { ready = condition() }
            if (ready) return
            Thread.sleep(100)
        }
        main { assertTrue("组件更新未完成，当前内容：${views.map { meta(it.second) }}", condition()) }
    }
}
