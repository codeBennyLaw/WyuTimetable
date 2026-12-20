package cn.wyu.timetable

import android.app.Activity
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.net.Uri
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.Stage
import cn.wyu.timetable.ui.agenda.AgendaPage
import cn.wyu.timetable.ui.BottomPillBar
import cn.wyu.timetable.ui.SettingsPage
import cn.wyu.timetable.widget.WidgetUpdater
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId

/** 从系统实际解析的静态入口启动，覆盖独立任务转发及新旧 Intent 的生命周期。 */
@RunWith(AndroidJUnit4::class)
class LauncherShortcutTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val markers = mutableMapOf<String, String>()

    @Before fun setUp() = main {
        listOf("examCheckedDate", "scheduleCheckedDate").forEach {
            markers[it] = AppCore.prefs.getString(it)
            AppCore.prefs.putString(it, LocalDate.now(ZoneId.of("Asia/Shanghai")).toString())
        }
    }

    @After fun tearDown() = main {
        active().forEach(Activity::finish)
        markers.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
    }

    @Test fun manifestPublishesTheTwoRequestedShortcutsWithoutOpeningTheApp() {
        val shortcuts = shortcuts().sortedBy { it.rank }
        assertEquals(listOf("timetable", "agenda"), shortcuts.map { it.id })
        assertEquals(listOf("课表", "日程"), shortcuts.map { it.shortLabel.toString() })
        assertTrue(shortcuts.all { it.isDeclaredInManifest && it.isEnabled })
        assertTrue(shortcuts.all { it.activity!!.className == MainActivity::class.java.name })
        assertTrue(shortcuts.all { it.intents!!.single().component!!.className == LauncherShortcutActivity::class.java.name })
    }

    @Test fun bothShortcutsColdStartIntoTheirTargetPage() {
        for ((id, expected) in routes) {
            main { active().forEach(Activity::finish) }
            await { active().none { it is MainActivity } }
            launch(id)
            await { resumed()?.let { tab(it) == expected } == true && active().none { it is LauncherShortcutActivity } }
            main {
                assertEquals(1, active().filterIsInstance<MainActivity>().size)
                assertTrue(active().none { it is LauncherShortcutActivity })
            }
        }
    }

    @Test fun warmShortcutsReuseTheMainTaskAndKeepTheSettingsForm() {
        val original = startMain()
        var task = 0
        lateinit var input: EditText
        main {
            select(original, BottomPillBar.Tab.SETTINGS)
            val page = descendants(original.window.decorView).filterIsInstance<SettingsPage>().single()
            input = descendants(page).filterIsInstance<EditText>().first()
            input.setText("shortcut-fixture")
            task = original.taskId
        }
        for ((id, expected) in listOf(routes[1], routes[0], routes[1])) {
            launch(id)
            await { resumed()?.let { tab(it) == expected } == true }
            main {
                assertSame(original, resumed())
                assertEquals(task, resumed()!!.taskId)
                assertEquals(1, active().filterIsInstance<MainActivity>().size)
                assertEquals("shortcut-fixture", input.text.toString())
            }
        }
    }

    @Test fun recreationRestoresTheSelectedPageInsteadOfReplayingTheLastShortcut() {
        launch("agenda")
        await { resumed()?.let { tab(it) == BottomPillBar.Tab.AGENDA } == true }
        lateinit var original: MainActivity
        main { original = resumed()!!; select(original, BottomPillBar.Tab.SETTINGS); original.recreate() }
        await { resumed()?.let { it !== original && tab(it) == BottomPillBar.Tab.SETTINGS } == true }
        lateinit var restored: MainActivity
        main { restored = resumed()!! }
        launch("agenda")
        await { resumed()?.let { tab(it) == BottomPillBar.Tab.AGENDA } == true }
        main { assertSame(restored, resumed()) }
    }

    @Test fun widgetDateIntentsStillSelectTheRequestedAgendaDate() {
        val original = startMain()
        val date = LocalDate.now(ZoneId.of("Asia/Shanghai")).plusDays(3)
        main {
            context.startActivity(Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(WidgetUpdater.EXTRA_AGENDA_DATE, date.toString())
                data = Uri.parse("wyutimetable://agenda/$date")
            })
        }
        await { tab(original) == BottomPillBar.Tab.AGENDA }
        main {
            val page = descendants(original.window.decorView).filterIsInstance<AgendaPage>().single()
            assertEquals(date, field(page, "day"))
        }
    }

    @Test fun widgetPendingIntentReusesActivityAndRecreationDoesNotReplayItsDate() {
        val original = startMain()
        val date = LocalDate.now(ZoneId.of("Asia/Shanghai")).plusDays(3)
        main { WidgetUpdater.openApp(context, agendaDate = date.toString()).send() }
        await { resumed()?.let { tab(it) == BottomPillBar.Tab.AGENDA } == true }
        main {
            assertSame(original, resumed())
            assertEquals(1, active().filterIsInstance<MainActivity>().size)
            assertNull(original.intent.getStringExtra(WidgetUpdater.EXTRA_AGENDA_DATE))
            assertNull(original.intent.data)
            select(original, BottomPillBar.Tab.SETTINGS)
            original.recreate()
        }
        await { resumed()?.let { it !== original && tab(it) == BottomPillBar.Tab.SETTINGS } == true }
    }

    @Test fun anUnknownShortcutActionFinishesWithoutRedirectingTheMainPage() {
        val original = startMain()
        var bridgeCreated = false
        val monitor = ActivityLifecycleMonitorRegistry.getInstance()
        val callback = ActivityLifecycleCallback { activity, stage ->
            if (activity is LauncherShortcutActivity && stage == Stage.CREATED) bridgeCreated = true
        }
        main {
            monitor.addLifecycleCallback(callback)
            select(original, BottomPillBar.Tab.SETTINGS)
            context.startActivity(Intent(context, LauncherShortcutActivity::class.java).apply {
                action = "cn.wyu.timetable.action.UNKNOWN"
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            })
        }
        try {
            await { bridgeCreated && resumed() === original && active().none { it is LauncherShortcutActivity } }
            main { assertEquals(BottomPillBar.Tab.SETTINGS, tab(original)) }
        } finally { main { monitor.removeLifecycleCallback(callback) } }
    }

    private val routes = listOf("timetable" to BottomPillBar.Tab.TIMETABLE, "agenda" to BottomPillBar.Tab.AGENDA)
    private fun shortcuts(): List<ShortcutInfo> = context.getSystemService(ShortcutManager::class.java).manifestShortcuts
    private fun launch(id: String) = main {
        val launch = Intent(shortcuts().single { it.id == id }.intents!!.single())
        // 静态入口由桌面附加这两个标记，不能只用普通 Activity 启动来掩盖任务清理问题。
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        context.startActivity(launch)
    }
    private fun startMain() = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
    private fun active(): Set<Activity> = Stage.entries.filter { it != Stage.DESTROYED }
        .flatMap { ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(it) }.toSet()
    private fun resumed() = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
        .filterIsInstance<MainActivity>().firstOrNull()
    private fun tab(activity: MainActivity) = field(activity, "tab") as BottomPillBar.Tab
    private fun select(activity: MainActivity, tab: BottomPillBar.Tab) {
        MainActivity::class.java.getDeclaredMethod("show", BottomPillBar.Tab::class.java, LocalDate::class.java)
            .apply { isAccessible = true }.invoke(activity, tab, null)
    }
    private fun field(value: Any, name: String) = value.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(value)
    private fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup)
        (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 8_000L
        while (SystemClock.uptimeMillis() < deadline) {
            var ready = false
            main { ready = condition() }
            if (ready) return
            Thread.sleep(40)
        }
        fail("等待桌面快捷操作超时")
    }
}
