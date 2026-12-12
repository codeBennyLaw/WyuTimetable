package cn.wyu.timetable.ui

import android.app.Dialog
import android.app.NotificationManager
import android.app.NotificationChannel
import android.content.Intent
import android.content.Context
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.view.inputmethod.InputMethodManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.activity.BackEventCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.reminder.LiveNotificationManager
import cn.wyu.timetable.update.UpdateDownloadNotification
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.FileInputStream
import java.time.LocalDate
import java.time.ZoneId
import cn.wyu.timetable.ui.dialog.DialogFrostedColumn
import cn.wyu.timetable.ui.dialog.GlassDialog

/** 真实返回事件与生命周期：退出当前标签页，弹窗则逐层处理返回。 */
@RunWith(AndroidJUnit4::class)
class MainBackNavigationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val saved = mutableMapOf<String, String>()
    private val activities = mutableListOf<MainActivity>()
    private val downloadChannel = "live_return_instrumentation"
    private val downloadId = 9140

    @Before fun setUp() = main {
        listOf("examCheckedDate", "scheduleCheckedDate").forEach {
            saved[it] = AppCore.prefs.getString(it)
            AppCore.prefs.putString(it, LocalDate.now(ZoneId.of("Asia/Shanghai")).toString())
        }
    }

    @After fun tearDown() = main {
        activities.forEach { GlassDialog.dismissAll(it); it.finish() }
        saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
        instrumentation.targetContext.getSystemService(NotificationManager::class.java).cancel(9102)
        instrumentation.targetContext.getSystemService(NotificationManager::class.java).deleteNotificationChannel(downloadChannel)
    }

    @Test fun coldLiveNotificationBackKeepsTheTaskAndCountdownOnEveryTab() {
        val context = instrumentation.targetContext
        val manager = context.getSystemService(NotificationManager::class.java)
        for (tab in BottomPillBar.Tab.entries) {
            main { activities.forEach { it.finish() } }
            assertTrue(LiveNotificationManager.postTest(context, live = true))
            await { manager.activeNotifications.any { it.id == 9102 } }
            val notification = manager.activeNotifications.single { it.id == 9102 }.notification
            notification.contentIntent.send()
            lateinit var activity: MainActivity
            await {
                val resumed = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>().singleOrNull()
                if (resumed != null) { activity = resumed; true } else false
            }
            activities += activity
            main { dock(activity).onTab!!(tab) }
            await {
                val host = field(activity, "content") as ViewGroup
                (0 until host.childCount).map(host::getChildAt).count { it.visibility == View.VISIBLE && settled(it) } == 1
            }
            back()
            await { !resumed(activity) }
            main {
                assertFalse("$tab：通知入口返回应将任务退到后台，而非结束主窗口", activity.isFinishing || activity.isDestroyed)
                assertEquals(tab, selected(activity))
            }
            assertTrue("$tab：返回不能移除实时通知", manager.activeNotifications.any { it.id == 9102 })
        }
    }

    @Test fun systemBackLeavesEveryRootTabWithoutSwitchingToTimetable() {
        for (tab in BottomPillBar.Tab.entries) {
            val activity = launch(tab)
            back()
            awaitBackground(activity)
            main { assertEquals("退出前不应切换标签页", tab, selected(activity)) }
        }
    }

    @Suppress("DEPRECATION")
    @Test fun legacyBackAlsoLeavesAgendaAndSettingsDirectly() {
        for (tab in listOf(BottomPillBar.Tab.AGENDA, BottomPillBar.Tab.SETTINGS)) {
            val activity = launch(tab)
            main { activity.onBackPressed() }
            awaitBackground(activity)
            main { assertEquals(tab, selected(activity)) }
        }
    }

    @Test fun backClosesNestedDialogsBeforeLeavingTheSelectedTab() {
        for (tab in BottomPillBar.Tab.entries) {
            val activity = launch(tab)
            val parent = open(activity, "父层")
            val child = open(activity, "子层")
            back()
            await { !child.isShowing && parent.window!!.decorView.hasWindowFocus() }
            main {
                assertTrue(parent.isShowing)
                assertTrue(resumed(activity))
                assertEquals(tab, selected(activity))
            }
            back()
            await { !parent.isShowing && !GlassDialog.hasOpenDialogs(activity) && activity.hasWindowFocus() }
            main {
                assertTrue(resumed(activity))
                assertEquals(tab, selected(activity))
            }
            back()
            awaitBackground(activity)
            main { assertEquals(tab, selected(activity)) }
        }
    }

    @Test fun hostBackProgressPreviewsAndClosesOnlyTheTopDialog() {
        org.junit.Assume.assumeTrue(android.animation.ValueAnimator.areAnimatorsEnabled())
        val activity = launch(BottomPillBar.Tab.SETTINGS)
        val parent = open(activity, "编辑")
        val child = open(activity, "确认")
        val dispatcher = activity.onBackPressedDispatcher
        val start = BackEventCompat(1f, 0f, 0f, BackEventCompat.EDGE_LEFT)
        val progress = BackEventCompat(140f, 0f, .65f, BackEventCompat.EDGE_LEFT)
        lateinit var panel: View
        main {
            panel = descendants(child.window!!.decorView).filterIsInstance<DialogFrostedColumn>().single().parent as View
            dispatcher.dispatchOnBackStarted(start)
            dispatcher.dispatchOnBackProgressed(progress)
            assertTrue("主窗口收到进度时，弹窗在松手前缩小", panel.scaleX < .95f)
            assertTrue(parent.isShowing && child.isShowing)
            dispatcher.dispatchOnBackCancelled()
        }
        await { settled(panel) && child.isShowing }
        main {
            dispatcher.dispatchOnBackStarted(start)
            dispatcher.dispatchOnBackProgressed(progress)
            dispatcher.onBackPressed()
        }
        await { !child.isShowing && parent.window!!.decorView.hasWindowFocus() }
        main {
            assertTrue(resumed(activity) && parent.isShowing)
            assertEquals(BottomPillBar.Tab.SETTINGS, selected(activity))
        }
    }

    @Test fun aDialogOpenedMidGestureDoesNotReceiveThePreviousDialogsBack() {
        val activity = launch(BottomPillBar.Tab.TIMETABLE)
        val parent = open(activity, "父层")
        val dispatcher = activity.onBackPressedDispatcher
        main {
            dispatcher.dispatchOnBackStarted(BackEventCompat(1f, 0f, 0f, BackEventCompat.EDGE_LEFT))
            dispatcher.dispatchOnBackProgressed(BackEventCompat(120f, 0f, .7f, BackEventCompat.EDGE_LEFT))
        }
        val child = open(activity, "子层")
        main { dispatcher.onBackPressed() }
        await { resumed(activity) && child.isShowing && parent.isShowing }
        main { dispatcher.onBackPressed() }
        await { !child.isShowing && parent.isShowing }
    }

    @Test fun backDuringTabExpansionDoesNotStartAReturnToTimetable() {
        for (tab in listOf(BottomPillBar.Tab.AGENDA, BottomPillBar.Tab.SETTINGS)) {
            val activity = launch(BottomPillBar.Tab.TIMETABLE)
            main { dock(activity).onTab!!(tab) }
            back()
            awaitBackground(activity)
            main { assertEquals(tab, selected(activity)) }
        }
    }

    @Test fun coldDownloadNotificationReturnsTheTaskToBackgroundOnEveryTab() {
        val manager = instrumentation.targetContext.getSystemService(NotificationManager::class.java)
        for (tab in BottomPillBar.Tab.entries) {
            main { activities.forEach { it.finish() } }
            val notification = downloadNotification()
            notification.contentIntent.send()
            val activity = awaitMain()
            main { dock(activity).onTab!!(tab) }
            await { selected(activity) == tab }
            back()
            awaitBackground(activity)
            assertTrue(manager.activeNotifications.any { it.id == downloadId })
        }
    }

    @Test fun repeatedCourseAndDownloadNotificationClicksReuseTheTaskAndSettingsForm() {
        val context = instrumentation.targetContext
        val manager = context.getSystemService(NotificationManager::class.java)
        val activity = launch(BottomPillBar.Tab.SETTINGS)
        lateinit var input: EditText
        main {
            input = descendants(activity.window.decorView).filterIsInstance<SettingsPage>().single()
                .let { descendants(it).filterIsInstance<EditText>().first() }
            input.setText("live-return-fixture")
        }
        assertTrue(LiveNotificationManager.postTest(context, live = true))
        await { manager.activeNotifications.any { it.id == 9102 } }
        val course = manager.activeNotifications.single { it.id == 9102 }.notification
        val download = downloadNotification()
        val task = activity.taskId
        for (notification in listOf(course, download, course, download)) {
            back()
            awaitBackground(activity)
            notification.contentIntent.send()
            assertSame("通知应恢复同一个主窗口", activity, awaitMain())
            notification.contentIntent.send()
            instrumentation.waitForIdleSync()
            main {
                val monitor = ActivityLifecycleMonitorRegistry.getInstance()
                val mainActivities = Stage.entries.filter { it != Stage.DESTROYED }.flatMap {
                    monitor.getActivitiesInStage(it).filterIsInstance<MainActivity>()
                }.distinct()
                assertEquals(1, mainActivities.size)
                assertSame(activity, mainActivities.single())
                assertEquals(task, activity.taskId)
                assertEquals(BottomPillBar.Tab.SETTINGS, selected(activity))
                assertEquals("live-return-fixture", input.text.toString())
            }
        }
    }

    @Test fun cancelledBackDoesNotLeaveOrChangeTheSelectedTab() {
        for (tab in BottomPillBar.Tab.entries) {
            val activity = launch(tab)
            main {
                val dispatcher = activity.onBackPressedDispatcher
                dispatcher.dispatchOnBackStarted(BackEventCompat(0f, 0f, 0f, BackEventCompat.EDGE_LEFT))
                dispatcher.dispatchOnBackProgressed(BackEventCompat(100f, 0f, .7f, BackEventCompat.EDGE_LEFT))
                dispatcher.dispatchOnBackCancelled()
                assertTrue(resumed(activity))
                assertEquals(tab, selected(activity))
                assertFalse(activity.isFinishing)
            }
            // 合成的预览取消继续走同一个 dispatcher；真实按键与输入法优先级由其余用例单独覆盖。
            main { activity.onBackPressedDispatcher.onBackPressed() }
            awaitBackground(activity)
        }
    }

    @Test fun nonRootWindowFallsBackToNormalBackWithoutMovingAnotherTask() {
        val base = launch(BottomPillBar.Tab.SETTINGS)
        main { base.startActivity(Intent(base, MainActivity::class.java)) }
        lateinit var child: MainActivity
        await {
            val current = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>().singleOrNull()
            if (current != null && current !== base) { child = current; true } else false
        }
        activities += child
        main { assertFalse(child.isTaskRoot) }
        back()
        await { resumed(base) && (child.isFinishing || child.isDestroyed) }
        main { assertEquals(BottomPillBar.Tab.SETTINGS, selected(base)) }
    }

    @Test fun backHidesTheKeyboardBeforeMovingTheTaskToBackground() {
        val previous = shell("settings get secure show_ime_with_hard_keyboard").trim()
        try {
            shell("settings put secure show_ime_with_hard_keyboard 1")
            val activity = launch(BottomPillBar.Tab.SETTINGS)
            main {
                val input = descendants(activity.window.decorView).filterIsInstance<SettingsPage>().single()
                    .let { descendants(it).filterIsInstance<EditText>().first() }
                input.requestFocus()
                (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                    .showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
            }
            fun keyboardVisible() = ViewCompat.getRootWindowInsets(activity.window.decorView)
                ?.isVisible(WindowInsetsCompat.Type.ime()) == true
            await { keyboardVisible() }
            back()
            await { !keyboardVisible() }
            main {
                assertTrue("第一次返回应先收起键盘", resumed(activity))
                assertEquals(BottomPillBar.Tab.SETTINGS, selected(activity))
            }
            back()
            awaitBackground(activity)
        } finally {
            shell(if (previous == "null") "settings delete secure show_ime_with_hard_keyboard"
                else "settings put secure show_ime_with_hard_keyboard $previous")
        }
    }

    private fun downloadNotification(): android.app.Notification {
        val context = instrumentation.targetContext
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(downloadChannel, "返回检查", NotificationManager.IMPORTANCE_LOW))
        val notification = UpdateDownloadNotification.create(context, downloadChannel, "3.2.5", 37)
        manager.notify(downloadId, notification)
        await { manager.activeNotifications.any { it.id == downloadId } }
        return notification
    }

    private fun awaitMain(): MainActivity {
        lateinit var activity: MainActivity
        await {
            val current = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>().singleOrNull()
            if (current != null) { activity = current; true } else false
        }
        if (activity !in activities) activities += activity
        return activity
    }

    private fun awaitBackground(activity: MainActivity) {
        await {
            ActivityLifecycleMonitorRegistry.getInstance().getLifecycleStageOf(activity) in setOf(Stage.STOPPED, Stage.DESTROYED)
        }
        main { assertFalse("应保留主窗口并将任务退到后台", activity.isFinishing || activity.isDestroyed) }
    }

    private fun launch(tab: BottomPillBar.Tab): MainActivity {
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        activities += activity
        main { dock(activity).onTab!!(tab) }
        await {
            val page = field(activity, when (tab) {
                BottomPillBar.Tab.TIMETABLE -> "timetablePage"
                BottomPillBar.Tab.AGENDA -> "morePage"
                BottomPillBar.Tab.SETTINGS -> "settingsPage"
            }) as? View
            resumed(activity) && activity.hasWindowFocus() && page != null && settled(page)
        }
        return activity
    }

    private fun open(activity: MainActivity, title: String): Dialog {
        lateinit var dialog: Dialog
        main { dialog = GlassDialog.show(activity, title, message = "返回行为检查", negative = null) }
        await {
            val decor = dialog.window!!.decorView
            decor.hasWindowFocus() && descendants(decor).filterIsInstance<DialogFrostedColumn>()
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
    private fun shell(command: String) = instrumentation.uiAutomation.executeShellCommand(command).use {
        FileInputStream(it.fileDescriptor).bufferedReader().use { reader -> reader.readText() }
    }
    private fun back() = shell("input keyevent KEYCODE_BACK")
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
