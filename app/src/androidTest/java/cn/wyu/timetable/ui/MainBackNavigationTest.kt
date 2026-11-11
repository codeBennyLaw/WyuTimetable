package cn.wyu.timetable.ui

import android.app.Dialog
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.FileInputStream
import java.time.LocalDate
import java.time.ZoneId

/** 真实返回事件与生命周期：退出当前标签页，弹窗则逐层处理返回。 */
@RunWith(AndroidJUnit4::class)
class MainBackNavigationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val saved = mutableMapOf<String, String>()
    private val activities = mutableListOf<MainActivity>()

    @Before fun setUp() = main {
        listOf("examCheckedDate", "scheduleCheckedDate").forEach {
            saved[it] = AppCore.prefs.getString(it)
            AppCore.prefs.putString(it, LocalDate.now(ZoneId.of("Asia/Shanghai")).toString())
        }
    }

    @After fun tearDown() = main {
        activities.forEach { GlassDialog.dismissAll(it); it.finish() }
        saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
    }

    @Test fun systemBackLeavesEveryRootTabWithoutSwitchingToTimetable() {
        for (tab in BottomPillBar.Tab.entries) {
            val activity = launch(tab)
            main { assertFalse("根页面应交给系统处理返回", activity.onBackPressedDispatcher.hasEnabledCallbacks()) }
            back()
            await { !resumed(activity) }
            main { assertEquals("退出前不应切换标签页", tab, selected(activity)) }
        }
    }

    @Suppress("DEPRECATION")
    @Test fun legacyBackAlsoLeavesAgendaAndSettingsDirectly() {
        for (tab in listOf(BottomPillBar.Tab.AGENDA, BottomPillBar.Tab.SETTINGS)) {
            val activity = launch(tab)
            main { activity.onBackPressed() }
            await { !resumed(activity) }
            main { assertEquals(tab, selected(activity)) }
        }
    }

    @Test fun backClosesNestedDialogsBeforeLeavingTheSelectedTab() {
        for (tab in BottomPillBar.Tab.entries) {
            val activity = launch(tab)
            val parent = open(activity, "父层")
            val child = open(activity, "子层")
            back()
            await { !child.isShowing }
            main {
                assertTrue(parent.isShowing)
                assertTrue(resumed(activity))
                assertEquals(tab, selected(activity))
            }
            back()
            await { !parent.isShowing && !GlassDialog.hasOpenDialogs(activity) }
            main {
                assertTrue(resumed(activity))
                assertEquals(tab, selected(activity))
            }
            back()
            await { !resumed(activity) }
            main { assertEquals(tab, selected(activity)) }
        }
    }

    @Test fun backDuringTabExpansionDoesNotStartAReturnToTimetable() {
        for (tab in listOf(BottomPillBar.Tab.AGENDA, BottomPillBar.Tab.SETTINGS)) {
            val activity = launch(BottomPillBar.Tab.TIMETABLE)
            main { dock(activity).onTab!!(tab) }
            back()
            await { !resumed(activity) }
            main { assertEquals(tab, selected(activity)) }
        }
    }

    private fun launch(tab: BottomPillBar.Tab): MainActivity {
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        activities += activity
        main { dock(activity).onTab!!(tab) }
        await {
            val page = field(activity, when (tab) {
                BottomPillBar.Tab.TIMETABLE -> "timetablePage"
                BottomPillBar.Tab.AGENDA -> "agendaPage"
                BottomPillBar.Tab.SETTINGS -> "settingsPage"
            }) as? View
            resumed(activity) && page != null && settled(page)
        }
        return activity
    }

    private fun open(activity: MainActivity, title: String): Dialog {
        lateinit var dialog: Dialog
        main { dialog = GlassDialog.show(activity, title, message = "返回行为检查", negative = null) }
        await {
            descendants(dialog.window!!.decorView).filterIsInstance<DialogFrostedColumn>()
                .singleOrNull()?.parent?.let { settled(it as View) } == true
        }
        return dialog
    }

    private fun settled(view: View) = view.width > 0 && view.alpha == 1f && view.scaleX == 1f && view.clipBounds == null
    private fun resumed(activity: MainActivity) = ActivityLifecycleMonitorRegistry.getInstance()
        .getActivitiesInStage(Stage.RESUMED).contains(activity)
    private fun dock(activity: MainActivity) = field(activity, "pill") as BottomPillBar
    private fun selected(activity: MainActivity) = field(activity, "tab") as BottomPillBar.Tab
    private fun field(value: Any, name: String) = value.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(value)
    private fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup)
        (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
    private fun back() = instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_BACK").use {
        FileInputStream(it.fileDescriptor).bufferedReader().use { reader -> reader.readText() }
    }
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10_000L
        while (SystemClock.uptimeMillis() < deadline) {
            var done = false
            main { done = condition() }
            if (done) return
            Thread.sleep(20)
        }
        fail("等待返回导航状态超时")
    }
}
