package cn.wyu.timetable.ui

import android.animation.ValueAnimator
import android.app.Dialog
import android.content.Intent
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId

/** 真实页面与入口坐标、连续操作及系统返回回调；同时检查可见性与缓存表单。 */
@RunWith(AndroidJUnit4::class)
class PageOriginTransitionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MainActivity
    private lateinit var host: FrameLayout
    private lateinit var dock: BottomPillBar
    private lateinit var scale: String
    private val saved = mutableMapOf<String, String>()
    private val dialogs = mutableListOf<Dialog>()

    @Before fun setUp() {
        scale = shell("settings get global animator_duration_scale").trim()
        shell("settings put global animator_duration_scale 1")
        main {
            listOf("examCheckedDate", "scheduleCheckedDate").forEach {
                saved[it] = AppCore.prefs.getString(it)
                AppCore.prefs.putString(it, LocalDate.now(ZoneId.of("Asia/Shanghai")).toString())
            }
        }
        activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        main { host = field(activity, "content") as FrameLayout; dock = field(activity, "pill") as BottomPillBar }
        await { host.width > 0 && ValueAnimator.areAnimatorsEnabled() }
    }

    @After fun tearDown() {
        main {
            dialogs.asReversed().forEach(Dialog::dismiss)
            if (::activity.isInitialized) activity.finish()
            saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
        }
        shell(if (scale == "null") "settings delete global animator_duration_scale" else "settings put global animator_duration_scale $scale")
    }

    @Test fun actualDockTapsExpandAndReturnTheWholePageToItsEntry() {
        val frames = mutableListOf<RectF>()
        var returning = false
        val closeFrames = mutableListOf<RectF>()
        val observer = ViewTreeObserver.OnPreDrawListener {
            page(BottomPillBar.Tab.AGENDA)?.takeIf { it.visibility == View.VISIBLE && it.alpha > 0f }?.let {
                assertEquals("真实页面等比收放", it.scaleX, it.scaleY, .0001f)
                (if (returning) closeFrames else frames) += it.surfaceBounds()
            }
            true
        }
        main { host.viewTreeObserver.addOnPreDrawListener(observer) }
        tap(BottomPillBar.Tab.AGENDA)
        await { page(BottomPillBar.Tab.AGENDA)?.let(::settled) == true }
        lateinit var source: RectF
        main {
            source = dock.originFor(BottomPillBar.Tab.AGENDA)!!.boundsIn(host)!!
            assertTrue("从实际底栏入口展开 source=$source frames=$frames animatorScale=${ValueAnimator.areAnimatorsEnabled()}",
                frames.any { it.width() < host.width * .8f })
            returning = true
        }
        tap(BottomPillBar.Tab.TIMETABLE)
        await { page(BottomPillBar.Tab.AGENDA)?.visibility == View.INVISIBLE && page(BottomPillBar.Tab.TIMETABLE)?.let(::settled) == true }
        main {
            host.viewTreeObserver.removeOnPreDrawListener(observer)
            assertTrue("关闭也沿同一入口缩小", closeFrames.any { it.width() < host.width * .3f })
            val last = closeFrames.last()
            assertEquals(source.centerX(), last.centerX(), 15f)
            assertEquals(source.centerY(), last.centerY(), 15f)
            val after = dock.originFor(BottomPillBar.Tab.AGENDA)!!.boundsIn(host)!!
            assertEquals("入口一直留在原位", source.centerX(), after.centerX(), 2f)
            assertEquals(source.centerY(), after.centerY(), 2f)
        }
    }

    @Test fun fastReversalsKeepTheCurrentPoseAndTheCachedForm() {
        select(BottomPillBar.Tab.SETTINGS)
        await { page(BottomPillBar.Tab.SETTINGS)?.let { it.alpha > 0f && it.clipBounds != null } == true }
        lateinit var settings: View
        main {
            settings = page(BottomPillBar.Tab.SETTINGS)!!
            val input = descendants(settings).filterIsInstance<EditText>().first()
            input.setText("cached-form")
            val pose = settings.surfaceBounds()
            dock.onTab!!(BottomPillBar.Tab.AGENDA)
            assertEquals("入场反向退出不重置姿态", pose, settings.surfaceBounds())
            dock.onTab!!(BottomPillBar.Tab.SETTINGS)
            assertEquals("再次选择承接收回中的真实窗口", pose, settings.surfaceBounds())
        }
        await { settled(settings) && visiblePages().size == 1 }
        main {
            assertEquals("cached-form", descendants(settings).filterIsInstance<EditText>().first().text.toString())
            assertSame(settings, visiblePages().single())
        }
    }

    @Test fun predictiveBackCanCancelRedragAndCommitWithoutJumping() {
        select(BottomPillBar.Tab.SETTINGS)
        await { page(BottomPillBar.Tab.SETTINGS)?.let(::settled) == true }
        val back = field(activity, "pageBack") as OnBackPressedCallback
        main {
            back.handleOnBackStarted(event(0f)); back.handleOnBackProgressed(event(.5f))
            val settings = page(BottomPillBar.Tab.SETTINGS)!!
            assertTrue(settings.surfaceBounds().width() < settings.width * .8f)
            val pose = settings.surfaceBounds()
            back.handleOnBackCancelled()
            assertEquals("取消直接承接当前姿态", pose, settings.surfaceBounds())
        }
        Thread.sleep(40)
        main {
            val settings = page(BottomPillBar.Tab.SETTINGS)!!
            val pose = settings.surfaceBounds()
            back.handleOnBackStarted(event(0f)); back.handleOnBackProgressed(event(0f))
            assertEquals("取消回弹中再次拖动不跳到终点", pose, settings.surfaceBounds())
            back.handleOnBackProgressed(event(.3f)); back.handleOnBackCancelled()
        }
        await { page(BottomPillBar.Tab.SETTINGS)?.let(::settled) == true && visiblePages().size == 1 }
        main {
            back.handleOnBackStarted(event(0f)); back.handleOnBackProgressed(event(.6f))
            val settings = page(BottomPillBar.Tab.SETTINGS)!!
            val pose = settings.surfaceBounds()
            back.handleOnBackPressed()
            assertEquals("提交返回不重置手势进度", pose, settings.surfaceBounds())
        }
        await { page(BottomPillBar.Tab.TIMETABLE)?.let(::settled) == true && visiblePages().size == 1 }
        main { assertEquals(BottomPillBar.Tab.TIMETABLE, field(activity, "tab")) }
    }

    @Test fun disablingSystemAnimationsDuringAPreviewRestoresOnlyTheCurrentPage() {
        select(BottomPillBar.Tab.SETTINGS)
        await { page(BottomPillBar.Tab.SETTINGS)?.let(::settled) == true }
        val back = field(activity, "pageBack") as OnBackPressedCallback
        main { back.handleOnBackStarted(event(0f)); back.handleOnBackProgressed(event(.5f)) }
        shell("settings put global animator_duration_scale 0")
        await { !ValueAnimator.areAnimatorsEnabled() }
        main { back.handleOnBackCancelled() }
        await { page(BottomPillBar.Tab.SETTINGS)?.let(::settled) == true && visiblePages().size == 1 }
        select(BottomPillBar.Tab.TIMETABLE)
        main { assertTrue(settled(page(BottomPillBar.Tab.TIMETABLE)!!)); assertEquals(1, visiblePages().size) }
    }

    @Test fun selectingTheCurrentPageDuringBackPreviewAlsoRemovesThePreviewBackground() {
        select(BottomPillBar.Tab.SETTINGS)
        await { page(BottomPillBar.Tab.SETTINGS)?.let(::settled) == true }
        val back = field(activity, "pageBack") as OnBackPressedCallback
        main {
            back.handleOnBackStarted(event(0f)); back.handleOnBackProgressed(event(.5f))
            assertEquals(2, visiblePages().size)
            dock.onTab!!(BottomPillBar.Tab.SETTINGS)
        }
        await { page(BottomPillBar.Tab.SETTINGS)?.let(::settled) == true && visiblePages().size == 1 }
        main { assertSame(page(BottomPillBar.Tab.SETTINGS), visiblePages().single()) }
    }

    @Test fun aCoalescedFastBackGestureDoesNotCollapseThePageToZeroSize() {
        select(BottomPillBar.Tab.SETTINGS)
        await { page(BottomPillBar.Tab.SETTINGS)?.let(::settled) == true }
        val back = field(activity, "pageBack") as OnBackPressedCallback
        val widths = mutableListOf<Float>()
        lateinit var settings: View
        lateinit var source: RectF
        val listener = ViewTreeObserver.OnPreDrawListener {
            if (settings.visibility == View.VISIBLE && settings.alpha > 0f) widths += settings.surfaceBounds().width()
            true
        }
        main {
            settings = page(BottomPillBar.Tab.SETTINGS)!!
            source = dock.originFor(BottomPillBar.Tab.SETTINGS)!!.boundsIn(host)!!
            host.viewTreeObserver.addOnPreDrawListener(listener)
            back.handleOnBackStarted(event(0f)); back.handleOnBackProgressed(event(1f)); back.handleOnBackPressed()
        }
        await { settings.visibility == View.INVISIBLE && visiblePages().size == 1 }
        main {
            host.viewTreeObserver.removeOnPreDrawListener(listener)
            assertTrue("快速返回也应持续绘制窗口", widths.size > 2)
            val fittedWidth = settings.width * minOf(source.width() / settings.width, source.height() / settings.height)
            assertTrue("合并手势事件不能让窗口小于真实入口内的等比窗口：$widths", widths.all { it > fittedWidth * .8f })
        }
    }

    @Test @androidx.test.filters.SdkSuppress(minSdkVersion = 33)
    fun systemDurationScaleChangesTheTimingOfTheSameNativeViewMotion() {
        lateinit var view: View
        lateinit var motion: DialogOriginMotion
        main {
            view = View(activity).apply { setBackgroundColor(android.graphics.Color.BLUE) }
            activity.addContentView(view, FrameLayout.LayoutParams(600, 700).apply { leftMargin = 100; topMargin = 300 })
            motion = DialogOriginMotion(view, dock.originFor(BottomPillBar.Tab.SETTINGS))
        }
        await { view.width > 0 }
        val durations = mutableListOf<Long>()
        for (requested in listOf(1f, 2f)) {
            shell("settings put global animator_duration_scale $requested")
            await { ValueAnimator.getDurationScale() == requested }
            val started = SystemClock.uptimeMillis()
            main { motion.hide(); assertTrue(motion.enter()) }
            await { !motion.isAnimating && settled(view) }
            durations += SystemClock.uptimeMillis() - started
        }
        assertTrue("两倍系统时长应明显变慢：$durations", durations[1] > durations[0] * 1.5f)
        assertTrue("不能持续等待或多放一段动画：$durations", durations[1] < durations[0] * 2.8f)
        main { (view.parent as ViewGroup).removeView(view) }
    }

    @Test fun aSelectionMenuReturnsBeforeTheNextWindowUsesTheSurvivingEntry() {
        lateinit var trigger: TextView
        lateinit var menu: Dialog
        var replacement: Dialog? = null
        main {
            trigger = TextView(activity).apply {
                text = "入口"
                setOnDialogClickListener {
                    menu = GlassDialog.showList(activity, "选择操作", listOf("继续")) {
                        replacement = GlassDialog.show(activity, "下一步", message = "保留自己的正文", positive = "关闭", negative = null).also(dialogs::add)
                    }.also(dialogs::add)
                }
            }
            activity.addContentView(trigger, FrameLayout.LayoutParams(240, 120).apply { leftMargin = 80; topMargin = 180 })
        }
        await { trigger.width > 0 }
        main { trigger.performClick() }
        await { settled(panel(menu)) }
        main {
            text(menu, "继续").performClick()
            assertTrue(menu.isShowing)
            assertNull("不重叠打开一个即将失去入口的新窗口", replacement)
        }
        await { !menu.isShowing && replacement?.isShowing == true && settled(panel(replacement!!)) }
        val returns = mutableListOf<RectF>()
        lateinit var source: RectF
        main {
            val view = panel(replacement!!)
            source = DialogOrigin(trigger).boundsIn(view.parent as View)!!
            view.viewTreeObserver.addOnPreDrawListener { if (view.alpha > 0f) returns += view.surfaceBounds(); true }
            GlassDialog.dismiss(replacement!!)
        }
        await { !replacement!!.isShowing }
        main {
            assertTrue("后续窗口仍有收回轨迹", returns.size > 2)
            assertTrue(returns.last().width() < returns.first().width() * .6f)
            assertEquals(source.centerX(), returns.last().centerX(), 15f)
            assertEquals(source.centerY(), returns.last().centerY(), 15f)
        }
    }

    @Test fun switchingWarmPagesDoesNotRemeasureOrRelayoutTheirTrees() {
        class CountingPage : FrameLayout(activity) {
            var measures = 0
            var layouts = 0
            override fun onMeasure(w: Int, h: Int) { measures++; super.onMeasure(w, h) }
            override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
                layouts++; super.onLayout(changed, l, t, r, b)
            }
        }
        lateinit var container: FrameLayout
        lateinit var first: CountingPage
        lateinit var second: CountingPage
        lateinit var transitions: PageTransitions
        main {
            container = FrameLayout(activity)
            first = CountingPage(); second = CountingPage()
            container.addView(first, FrameLayout.LayoutParams(-1, -1))
            container.addView(second, FrameLayout.LayoutParams(-1, -1))
            activity.addContentView(container, FrameLayout.LayoutParams(-1, -1))
            transitions = PageTransitions(container, dock)
            transitions.show(first, BottomPillBar.Tab.TIMETABLE, false)
            transitions.show(second, BottomPillBar.Tab.AGENDA, false)
        }
        await { settled(second) && !container.isLayoutRequested }
        main {
            first.measures = 0; first.layouts = 0; second.measures = 0; second.layouts = 0
            transitions.show(first, BottomPillBar.Tab.TIMETABLE, true)
        }
        await { settled(first) && second.visibility == View.INVISIBLE }
        main { transitions.show(second, BottomPillBar.Tab.AGENDA, true) }
        await { settled(second) && first.visibility == View.INVISIBLE }
        main {
            assertEquals("暖切页无需重新测量", 0, first.measures + second.measures)
            assertEquals("暖切页无需重新布局", 0, first.layouts + second.layouts)
            assertFalse(first.isShown)
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, first.importantForAccessibility)
            transitions.cancel()
            (container.parent as ViewGroup).removeView(container)
        }
    }

    @Test fun returningToAnUnchangedTimetableKeepsItsExistingTextLayout() {
        select(BottomPillBar.Tab.TIMETABLE)
        await { page(BottomPillBar.Tab.TIMETABLE)?.let { settled(it) && field(it, "appliedSnapshot") != null } == true }
        lateinit var timetable: TimetablePage
        lateinit var heading: TextView
        lateinit var layout: android.text.Layout
        main {
            timetable = page(BottomPillBar.Tab.TIMETABLE) as TimetablePage
            heading = field(timetable, "weekLine") as TextView
            layout = heading.layout
            timetable.refresh(recenter = false)
        }
        (field(timetable, "refreshExecutor") as java.util.concurrent.ExecutorService)
            .submit {}.get(5, java.util.concurrent.TimeUnit.SECONDS)
        instrumentation.waitForIdleSync()
        main { assertSame("相同课表不重建标题文字布局", layout, heading.layout) }
    }

    @Test fun theFirstScheduledFrameAlreadyMovesAndTheInvisibleTailStopsScheduling() {
        lateinit var view: View
        lateinit var motion: DialogOriginMotion
        main {
            view = View(activity).apply { setBackgroundColor(android.graphics.Color.BLUE) }
            activity.addContentView(view, FrameLayout.LayoutParams(600, 700).apply { leftMargin = 100; topMargin = 300 })
            motion = DialogOriginMotion(view, dock.originFor(BottomPillBar.Tab.SETTINGS))
        }
        await { view.width > 0 }
        main {
            assertTrue(motion.enter())
            val start = view.surfaceBounds()
            motion.doFrame(System.nanoTime() + 8_333_333L)
            assertTrue("首个显示帧不能重复入口的静止姿态", view.surfaceBounds().width() > start.width())
            motion.cancel()
            motion.showImmediately()
            var completed = false
            assertTrue(motion.exit { completed = true })
            val started = System.nanoTime()
            for (frame in 1..90) {
                motion.doFrame(started + frame * 8_333_333L)
                if (completed) break
                assertTrue("不可见后不继续等待几何弹簧尾段", view.alpha > 1f / 255f)
            }
            assertTrue(completed)
            assertFalse(motion.isAnimating)
            assertEquals(0f, view.alpha, 0f)
            motion.cancel()
            (view.parent as ViewGroup).removeView(view)
        }
    }

    @Test fun delayedFirstFramesAndLongGapsCannotSkipTheEntryShape() {
        lateinit var view: View
        lateinit var motion: DialogOriginMotion
        var progress = 0f
        main {
            view = View(activity).apply { setBackgroundColor(android.graphics.Color.BLUE) }
            activity.addContentView(view, FrameLayout.LayoutParams(600, 700).apply { leftMargin = 100; topMargin = 300 })
            motion = DialogOriginMotion(view, dock.originFor(BottomPillBar.Tab.SETTINGS), { progress = it })
        }
        await { view.width > 0 }
        main {
            motion.enter()
            val started = System.nanoTime()
            motion.doFrame(started + 700_000_000L)
            assertTrue("首帧等待很久仍从入口附近开始：$progress", progress > 0f && progress < .35f)
            motion.doFrame(started + 1_500_000_000L)
            assertTrue("单次长卡帧不跳过全部中间形状：$progress", progress < .9f)
            motion.showImmediately()
            var closed = false
            motion.exit { closed = true }
            motion.doFrame(System.nanoTime() + 700_000_000L)
            assertFalse("收起首帧也不能因延迟直接消失", closed)
            assertTrue(progress > .65f)
            motion.cancel()
            (view.parent as ViewGroup).removeView(view)
        }
    }

    @Test fun liveSurfaceFadesAcrossMultipleFramesAndBackCancellationKeepsItsAlpha() {
        lateinit var view: View
        lateinit var motion: DialogOriginMotion
        val opening = mutableListOf<Float>()
        val closing = mutableListOf<Float>()
        var phase = 0
        var closed = false
        val listener = ViewTreeObserver.OnPreDrawListener {
            if (view.alpha > 0f && view.alpha < 1f) {
                if (phase == 0) opening += view.alpha else if (phase == 2) closing += view.alpha
            }
            true
        }
        main {
            view = View(activity).apply { setBackgroundColor(android.graphics.Color.BLUE) }
            activity.addContentView(view, FrameLayout.LayoutParams(600, 700).apply { leftMargin = 100; topMargin = 300 })
            motion = DialogOriginMotion(view, dock.originFor(BottomPillBar.Tab.SETTINGS))
        }
        await { view.width > 0 }
        try {
            main { motion.hide(); view.viewTreeObserver.addOnPreDrawListener(listener); motion.enter() }
            await { !motion.isAnimating && settled(view) }
            main {
                assertTrue("真实展开过程有多帧渐入：$opening", opening.count { it in .03f.. .97f } >= 3)
                assertTrue("首个可见帧不能接近全亮：$opening", opening.first() < .35f)
                phase = 1
                motion.beginBack(); motion.updateBack(.75f)
                val alpha = view.alpha
                assertTrue(alpha in .1f.. .95f)
                motion.cancelBack()
                assertEquals("返回取消承接当前透明度", alpha, view.alpha, 0f)
                motion.beginBack(); motion.updateBack(0f)
                assertEquals("再次拖动不重置渐变", alpha, view.alpha, 0f)
                motion.cancelBack()
            }
            await { !motion.isAnimating && settled(view) }
            main { phase = 2; motion.exit { closed = true } }
            await { closed }
            main {
                assertTrue("真实收回过程有多帧渐出：$closing", closing.count { it in .03f.. .97f } >= 4)
                assertTrue("渐出持续变淡", closing.zipWithNext().all { (a, b) -> b <= a })
                assertEquals(0f, view.alpha, 0f)
            }
        } finally {
            main { motion.cancel(); view.viewTreeObserver.removeOnPreDrawListener(listener); (view.parent as? ViewGroup)?.removeView(view) }
        }
    }

    private fun event(progress: Float) = BackEventCompat(0f, 0f, progress, BackEventCompat.EDGE_LEFT)
    private fun settled(view: View) = view.width > 0 && view.alpha == 1f && view.scaleX == 1f && view.scaleY == 1f && view.clipBounds == null
    private fun visiblePages() = (0 until host.childCount).map(host::getChildAt).filter { it.visibility == View.VISIBLE }
    private fun page(tab: BottomPillBar.Tab): View? = field(activity, when(tab) {
        BottomPillBar.Tab.TIMETABLE -> "timetablePage"; BottomPillBar.Tab.AGENDA -> "agendaPage"; BottomPillBar.Tab.SETTINGS -> "settingsPage"
    }) as? View
    private fun panel(dialog: Dialog) = descendants(dialog.window!!.decorView).filterIsInstance<DialogFrostedColumn>().single().parent as View
    private fun text(dialog: Dialog, value: String) = descendants(dialog.window!!.decorView).filterIsInstance<TextView>().single { it.text.toString() == value }
    private fun select(tab: BottomPillBar.Tab) = main { dock.onTab!!(tab) }
    private fun tap(tab: BottomPillBar.Tab) {
        lateinit var bounds: RectF
        main { bounds = dock.originFor(tab)!!.boundsIn(activity.window.decorView)!! }
        shell("input tap ${bounds.centerX().toInt()} ${bounds.centerY().toInt()}")
    }
    private fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
    private fun field(value: Any, name: String) = value.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(value)
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun shell(command: String) = instrumentation.uiAutomation.executeShellCommand(command).use { java.io.FileInputStream(it.fileDescriptor).bufferedReader().readText() }
    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) { var done = false; main { done = condition() }; if (done) return; Thread.sleep(12) }
        fail("等待页面转场超时")
    }
}
