package cn.wyu.timetable.ui

import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import cn.wyu.timetable.ui.timetable.TimetablePage
import cn.wyu.timetable.ui.academic.AcademicRecordPage

/** 阻塞独立模拟器的工作队列验证互斥；虚拟任务不访问教务或改写业务数据。 */
@RunWith(AndroidJUnit4::class)
class RefreshAdmissionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val saved = mutableMapOf<String, String>()
    private val gates = mutableListOf<CountDownLatch>()
    private lateinit var activity: MainActivity
    private lateinit var more: MorePage
    private lateinit var timetable: TimetablePage
    private val pages = linkedMapOf<MoreTab, AcademicRecordPage>()

    @Before fun setup() {
        main {
            check(AppCore.account.get() == null) { "只在无真实账号的独立模拟器运行" }
            for (key in listOf("examCheckedDate", "scheduleCheckedDate")) {
                saved[key] = AppCore.prefs.getString(key)
                AppCore.prefs.putString(key, java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString())
            }
        }
        activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        await { activity.hasWindowFocus() }
        main {
            timetable = field(activity, "timetablePage") as TimetablePage
            (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.AGENDA)
            more = field(activity, "morePage") as MorePage
        }
        for (tab in listOf(MoreTab.EXAMS, MoreTab.FITNESS, MoreTab.CREDITS)) {
            select(tab)
            await { descendants(more).filterIsInstance<AcademicRecordPage>().firstOrNull { it.tab == tab }?.let {
                pages[tab] = it; !loading(it) && it.alpha == 1f && it.clipBounds == null
            } == true }
        }
        await { !AppCore.syncEngine.isRunning && buttons().all { button(it).isEnabled } }
    }

    @After fun cleanup() {
        gates.forEach { it.countDown() }
        await { !AppCore.syncEngine.isRunning }
        main { activity.finish(); saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) } }
    }

    @Test fun eachReadingRefreshDimsAllFourButtonsAndRejectsOtherClicksAcrossTabs() {
        for ((tab, page) in pages) {
            select(tab)
            await { !loading(page) && page.alpha == 1f && page.clipBounds == null }
            val gate = CountDownLatch(1).also { gates += it }
            val started = CountDownLatch(1)
            recordExecutor(page).execute { started.countDown(); gate.await(12, TimeUnit.SECONDS) }
            assertTrue(started.await(3, TimeUnit.SECONDS))
            val untouched = (listOf<Any>(timetable) + pages.values).filter { it !== page }.associateWith { owner ->
                val feedback = refreshFeedbackOf(owner)
                feedback.contentDescription
            }
            try {
                main { button(refresh(page)).performClick() }
                await { AppCore.syncEngine.isRunning && buttons().none { button(it).isEnabled } }
                main {
                    buttons().forEach {
                        assertTrue("刷新图标明显变暗", (field(it, "icon") as View).alpha < .5f)
                        button(it).performClick()
                    }
                    assertTrue(field(page, "manualRefreshPending") as Boolean)
                    untouched.forEach { (owner, description) ->
                        assertEquals("被禁用的入口不追加提示", description, refreshFeedbackOf(owner).contentDescription)
                        if (owner is AcademicRecordPage) assertFalse(field(owner, "manualRefreshPending") as Boolean)
                    }
                    assertTrue("排序不被刷新锁禁用", button(field(pages.getValue(MoreTab.EXAMS), "sort") as DockRefreshButton).isEnabled)
                }
                for (target in pages.keys) {
                    select(target)
                    await { pages.getValue(target).alpha == 1f && pages.getValue(target).clipBounds == null }
                    main { assertFalse(button(refresh(pages.getValue(target))).isEnabled) }
                }
                capture("411-refresh-exclusive-${tab.name.lowercase()}")
            } finally { gate.countDown() }
            await { !AppCore.syncEngine.isRunning && pages.values.none { loading(it) } && buttons().all { button(it).isEnabled } }
            main { buttons().forEach { assertEquals(1f, (field(it, "icon") as View).alpha, 0f) } }
        }
    }

    @Test fun confirmCancellationFromAnotherTabKeepsTheOriginalReadingState() {
        for ((tab, page) in pages) {
            select(tab)
            await { !loading(page) && page.alpha == 1f && activity.hasWindowFocus() }
            val originalRows = field(page, "rows")
            val originalTime = field(page, "updated")
            val gate = CountDownLatch(1).also { gates += it }
            val started = CountDownLatch(1)
            recordExecutor(page).execute { started.countDown(); gate.await(12, TimeUnit.SECONDS) }
            assertTrue(started.await(3, TimeUnit.SECONDS))
            val feedback = refreshFeedbackOf(page)
            fun cancelButton() = descendants(feedback).singleOrNull { it.contentDescription == "取消刷新" && it.isShown }
            fun dialog() = field(feedback, "confirmation") as? android.app.Dialog
            fun press(text: String) = main {
                val current = requireNotNull(dialog())
                descendants(current.window!!.decorView).filterIsInstance<android.widget.TextView>()
                    .single { it.text.toString() == text }.performClick()
            }
            try {
                main {
                    button(refresh(page)).performClick()
                    (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.TIMETABLE)
                }
                await { AppCore.syncEngine.isRunning && cancelButton() != null }
                main { cancelButton()!!.performClick() }
                await { dialog()?.window?.decorView?.hasWindowFocus() == true }
                tapOutsideDialog(requireNotNull(dialog()))
                await { dialog() == null }
                main {
                    assertTrue("点空白关闭确认后继续刷新", AppCore.syncEngine.isRunning)
                    cancelButton()!!.performClick()
                }
                await { dialog()?.window?.decorView?.hasWindowFocus() == true }
                instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                await { dialog() == null }
                main {
                    assertTrue("返回关闭确认后继续刷新", AppCore.syncEngine.isRunning)
                    cancelButton()!!.performClick()
                }
                await { dialog()?.window?.decorView?.hasWindowFocus() == true }
                press("确认")
            } finally { gate.countDown() }
            await { !AppCore.syncEngine.isRunning && !loading(page) && feedback.contentDescription == "已取消刷新" }
            main {
                assertSame(originalRows, field(page, "rows"))
                assertEquals(originalTime, field(page, "updated"))
                assertFalse(field(page, "manualRefreshPending") as Boolean)
            }
            await { !feedback.isShown }
        }
    }

    @Test fun existingSyncWorkBlocksReadRefreshAndRepeatedCloseCannotUnlockTheNextTask() {
        val executor = Executors.newSingleThreadExecutor()
        val gate = CountDownLatch(1).also { gates += it }
        val started = CountDownLatch(1)
        val task = executor.submit {
            requireNotNull(AppCore.syncEngine.acquireReadRefresh()).use { started.countDown(); gate.await(12, TimeUnit.SECONDS) }
        }
        try {
            assertTrue(started.await(3, TimeUnit.SECONDS))
            await { buttons().none { button(it).isEnabled } }
            main {
                assertNull(AppCore.syncEngine.acquireReadRefresh())
                assertFalse(AppCore.syncEngine.syncSemester("fixture", "fixture"))
                buttons().forEach { button(it).performClick() }
                (listOf<Any>(timetable) + pages.values).forEach { assertFalse(refreshFeedbackOf(it).isShown) }
            }
        } finally { gate.countDown(); task.get(3, TimeUnit.SECONDS); executor.shutdownNow() }
        await { !AppCore.syncEngine.isRunning && buttons().all { button(it).isEnabled } }
        lateinit var first: AutoCloseable
        main { first = requireNotNull(AppCore.syncEngine.acquireReadRefresh()); first.close() }
        await { !AppCore.syncEngine.isRunning }
        val second = AppCore.syncEngine.acquireReadRefresh()!!
        try { first.close(); SystemClock.sleep(80); main { assertTrue(AppCore.syncEngine.isRunning) } }
        finally { second.close() }
        await { !AppCore.syncEngine.isRunning }
    }

    @Test fun refreshAndImmediateTabSwitchDisableOtherButtonsBeforeTheMainLoopContinues() {
        for ((source, page) in pages) {
            main { (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.AGENDA) }
            select(source)
            await { pages.values.none { loading(it) } && page.alpha == 1f && page.clipBounds == null }
            val gate = CountDownLatch(1).also { gates += it }
            val started = CountDownLatch(1)
            recordExecutor(page).execute { started.countDown(); gate.await(12, TimeUnit.SECONDS) }
            assertTrue(started.await(3, TimeUnit.SECONDS))
            try {
                main {
                    button(refresh(page)).performClick()
                    assertTrue(AppCore.syncEngine.isRunning)
                    // 整段操作不让出主线程，覆盖旧实现 post 状态通知留下的空档。
                    buttons().forEach { assertFalse("刷新开始这一轮立即禁用其他入口", button(it).isEnabled) }
                    for ((tab, target) in pages) {
                        descendants(more).single { it.contentDescription == "更多：${tab.label}" }.performClick()
                        assertFalse("切到 $tab 的当下已禁用", button(refresh(target)).isEnabled)
                        val token = field(target, "token")
                        tapHost(refresh(target))
                        button(refresh(target)).performClick()
                        assertFalse("禁用入口不播放按压反馈", button(refresh(target)).isPressed)
                        assertEquals("禁用点击不提交新请求", token, field(target, "token"))
                        if (target !== page) assertFalse(field(target, "manualRefreshPending") as Boolean)
                    }
                    (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.TIMETABLE)
                    val timetableRefresh = field(timetable, "refreshAction") as DockRefreshButton
                    assertFalse(button(timetableRefresh).isEnabled)
                    tapHost(timetableRefresh)
                    assertNull("课表不重复接入当前任务", field(timetable, "manualRefreshSemester"))
                }
            } finally { gate.countDown() }
            await { !AppCore.syncEngine.isRunning && pages.values.none { loading(it) } && buttons().all { button(it).isEnabled } }
        }
    }

    @Test fun touchAndNewControlsCheckTheLockBeforeABackgroundNotificationIsDelivered() {
        val worker = Executors.newSingleThreadExecutor()
        val acquired = CountDownLatch(1)
        val gate = CountDownLatch(1).also { gates += it }
        try {
            main {
                worker.execute {
                    val permit = requireNotNull(AppCore.syncEngine.acquireReadRefresh())
                    try { acquired.countDown(); gate.await(10, TimeUnit.SECONDS) } finally { permit.close() }
                }
                assertTrue(acquired.await(3, TimeUnit.SECONDS))
                // 后台状态通知仍在主线程队列中，构造和触摸入口必须直接读到已占用的锁。
                var clicks = 0
                val fresh = DockRefreshButton(activity, "刷新样例", refreshControl = true) { clicks++ }
                assertFalse("新控件在第一次绘制前已禁用", button(fresh).isEnabled)
                button(fresh).performClick()
                val existing = refresh(pages.getValue(MoreTab.CREDITS))
                tapHost(existing)
                assertFalse("现有控件在 DOWN 时立刻禁用", button(existing).isEnabled)
                assertFalse(button(existing).isPressed)
                assertEquals(0, clicks)
                assertTrue("排序入口保持可用", button(field(pages.getValue(MoreTab.EXAMS), "sort") as DockRefreshButton).isEnabled)
            }
        } finally { gate.countDown(); worker.shutdown(); assertTrue(worker.awaitTermination(3, TimeUnit.SECONDS)) }
        await { !AppCore.syncEngine.isRunning && buttons().all { button(it).isEnabled } }
    }

    @Test fun rejectedWorkerReleasesTheSharedLock() {
        val executor = Executors.newSingleThreadExecutor().apply { shutdownNow() }
        lateinit var page: AcademicRecordPage
        main {
            page = AcademicRecordPage(activity, MoreTab.CREDITS, executor, {}, { _, _ -> }, {})
            (field(activity, "rootView") as ViewGroup).addView(page, ViewGroup.LayoutParams(-1, -1))
            button(refresh(page)).performClick()
        }
        await { !AppCore.syncEngine.isRunning && !loading(page) && buttons().all { button(it).isEnabled } }
        main { (page.parent as ViewGroup).removeView(page) }
    }

    private fun select(tab: MoreTab) = main { descendants(more).single { it.contentDescription == "更多：${tab.label}" }.performClick() }
    private fun recordExecutor(page: AcademicRecordPage) = field(page, "executor") as ExecutorService
    private fun refresh(page: AcademicRecordPage) = field(page, "refresh") as DockRefreshButton
    private fun buttons() = listOf(field(timetable, "refreshAction") as DockRefreshButton) + pages.values.map(::refresh)
    private fun button(host: DockRefreshButton) = field(host, "button") as View
    private fun loading(page: AcademicRecordPage) = field(page, "loading") as Boolean
    private fun tapOutsideDialog(dialog: android.app.Dialog) {
        var x = 0f
        var y = 0f
        main {
            val decor = dialog.window!!.decorView
            val location = IntArray(2).also(decor::getLocationOnScreen)
            x = location[0] + decor.width / 2f
            y = location[1] + decor.height * .17f
        }
        val now = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(now, SystemClock.uptimeMillis(), action, x, y, 0)
            try { instrumentation.sendPointerSync(event) } finally { event.recycle() }
        }
    }

    private fun tapHost(host: DockRefreshButton) {
        val now = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(now, now, action, host.width / 2f, host.height / 2f, 0)
            try { host.dispatchTouchEvent(event) } finally { event.recycle() }
        }
    }
    private fun capture(name: String) {
        val bitmap = instrumentation.uiAutomation.takeScreenshot()!!
        java.io.File(activity.getExternalFilesDir(null), "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
    private fun field(target: Any, name: String) = target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)
    private fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup)
        (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun await(check: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < end) { var ready = false; main { ready = check() }; if (ready) return; SystemClock.sleep(25) }
        fail("等待共享刷新状态超时")
    }
}
