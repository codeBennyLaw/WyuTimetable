package cn.wyu.timetable.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.widget.ListView
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import cn.wyu.timetable.R
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.TimetableApplication
import cn.wyu.timetable.data.StoredCourse
import cn.wyu.timetable.data.SemesterInfo
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import java.io.File

@RunWith(AndroidJUnit4::class)
class WidgetCalendarRefreshTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val manager get() = AppWidgetManager.getInstance(context)
    private lateinit var host: AppWidgetHost
    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var container: FrameLayout
    private lateinit var activity: MainActivity
    private lateinit var hostContext: Context
    private val saved = mutableMapOf<String, String>()
    private val views = mutableListOf<Pair<Int, AppWidgetHostView>>()
    private var phase = "initial"
    private val themeChecks = mutableMapOf<Int, String>()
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
            activity.addContentView(container, FrameLayout.LayoutParams(800, 2500))
        }
        main {
            // 桌面进程使用系统配置，不能借用课表 Activity 动态覆盖过的资源。
            hostContext = activity.createConfigurationContext(Configuration(activity.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                    (Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)
            })
            host = AppWidgetHost(context, (System.nanoTime() and 0x3fffffff).toInt())
            host.startListening()
            listOf(WeekWidgetProvider::class.java, UpcomingWidgetProvider::class.java,
                WeekWidgetProvider::class.java, UpcomingWidgetProvider::class.java).forEach { provider ->
                val id = host.allocateAppWidgetId()
                assertTrue(manager.bindAppWidgetIdIfAllowed(id, ComponentName(context, provider)))
                val info = manager.getAppWidgetInfo(id)
                assertEquals("组件需保留系统定期更新兜底", 1_800_000, info.updatePeriodMillis)
                val view = host.createView(hostContext, id, info)
                container.addView(view, FrameLayout.LayoutParams(800, 600).apply { topMargin = views.size * 620 })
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
        val semester = "widget-theme-${System.nanoTime()}"
        val previousSemester = AppCore.prefs.selectedSemester
        val tomorrow = LocalDate.now(ZoneId.of("Asia/Shanghai")).plusDays(1)
        AppCore.courses.upsertSemester(SemesterInfo(semester, "组件主题测试", true, 1, 0))
        AppCore.courses.insert(StoredCourse(semester = semester, week = 1, dayOfWeek = tomorrow.dayOfWeek.value,
            periodStart = 1, periodEnd = 2, periods = setOf(1, 2), name = "组件主题测试课程", location = "测试教室",
            date = tomorrow.toString(), startTime = "08:15", endTime = "09:50"))
        AppCore.prefs.selectedSemester = semester
        try {
            val existingHosts = views.map { it.second }
            for (mode in listOf("dark", "light", "dark", "light", "dark", "light", "dark", "light", "system")) {
                phase = "$mode update"
                main {
                    AppCore.prefs.themeMode = mode
                    MainActivity::class.java.getDeclaredMethod("requestTheme", String::class.java)
                        .apply { isAccessible = true }.invoke(activity, mode)
                }
                val night = when (mode) {
                    "dark" -> true
                    "light" -> false
                    else -> (Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
                }
                val config = Configuration(context.resources.configuration).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                        if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                }
                val expected = when (mode) {
                    "dark" -> context.getColor(R.color.widget_on_surface_dark)
                    "light" -> context.getColor(R.color.widget_on_surface_light)
                    else -> context.createConfigurationContext(config).getColor(R.color.on_surface)
                }
                // 之前只检查标题，无法发现外框和列表已经使用不同主题。
                await { views.all { hasConsistentTheme(it.second, expected, night) } }
                main { views.indices.forEach { assertSame(existingHosts[it], views[it].second) } }
                main {
                    val bitmap = Bitmap.createBitmap(800, 2500, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(bitmap)
                    canvas.drawColor(if (night) Color.BLACK else Color.WHITE)
                    container.draw(canvas)
                    File(context.getExternalFilesDir(null), "widgets-synced-$mode.png").outputStream().use {
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                    bitmap.recycle()
                }
            }
            // 桌面暂停接收期间连续切换，恢复后只能显示最后一次主题；始终保留原组件实例。
            for (target in listOf("light", "dark")) {
                main {
                    host.stopListening()
                    for (mode in listOf(target, if (target == "dark") "light" else "dark", target)) {
                        AppCore.prefs.themeMode = mode
                        MainActivity::class.java.getDeclaredMethod("requestTheme", String::class.java)
                            .apply { isAccessible = true }.invoke(activity, mode)
                    }
                }
                Thread.sleep(500)
                main { host.startListening() }
                val expected = context.getColor(if (target == "dark") R.color.widget_on_surface_dark else R.color.widget_on_surface_light)
                phase = "$target resume"
                await { views.all { hasConsistentTheme(it.second, expected, target == "dark") } }
            }
            main {
                // 验证直接提交列表后，点击课程仍能打开对应日期。
                phase = "course click"
                val list = views.first().second.findViewById<ListView>(R.id.widget_list)
                val child = list.getChildAt(1 - list.firstVisiblePosition)
                assertNotNull(child)
                list.performItemClick(child, 1, list.adapter.getItemId(1))
            }
            // CLEAR_TOP 可能重建标准启动模式的 Activity，应检查实际接收日期的前台实例。
            await { ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>().any {
                    it.intent.getStringExtra(WidgetUpdater.EXTRA_AGENDA_DATE) == tomorrow.toString()
                } }
        } finally {
            AppCore.prefs.selectedSemester = previousSemester
            AppCore.courses.deleteSemesterCourses(semester)
            AppCore.courses.deleteSemesters(listOf(semester))
        }
    }

    private fun hasConsistentTheme(view: AppWidgetHostView, textColor: Int, night: Boolean): Boolean {
        val title = view.findViewById<TextView>(R.id.widget_title) ?: return false
        val names = descendants(view).filterIsInstance<TextView>().filter {
            it.id == R.id.widget_course_name && it.text == "组件主题测试课程"
        }.toList()
        val cards = descendants(view).filter { it.id == R.id.widget_course_card }.toList()
        val background = backgroundPixel(view.findViewById(R.id.widget_root), Color.WHITE) ?: return false
        fun matches(color: Int) = if (night) Color.red(color) < 120 else Color.red(color) > 200
        themeChecks[view.appWidgetId] = "night=$night expected=${Integer.toHexString(textColor)} bg=${Integer.toHexString(background)} cards=${cards.map { backgroundPixel(it, background)?.let(Integer::toHexString) }} names=${names.map { it.isShown && it.measuredHeight > 0 }}"
        return title.currentTextColor == textColor && names.isNotEmpty() &&
            names.all { it.currentTextColor == textColor && it.isShown && it.measuredHeight > 0 } &&
            matches(background) && cards.isNotEmpty() &&
            cards.all { card -> backgroundPixel(card, background)?.let(::matches) == true }
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
    }

    private fun backgroundPixel(view: View, backdrop: Int): Int? {
        val background = view.background ?: return null
        val bitmap = Bitmap.createBitmap(240, 160, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(backdrop)
        val bounds = Rect(background.bounds)
        background.setBounds(0, 0, 240, 160)
        background.draw(canvas)
        background.bounds = bounds
        val pixel = bitmap.getPixel(120, 80)
        bitmap.recycle()
        return pixel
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
        main { assertTrue("组件更新未完成（$phase），$themeChecks；当前内容：${views.map { (_, view) -> descendants(view).filterIsInstance<TextView>().map { "${it.id}:${it.text}:${Integer.toHexString(it.currentTextColor)}" }.toList() }}", condition()) }
    }
}
