package cn.wyu.timetable.ui

import android.animation.ValueAnimator
import android.app.Dialog
import android.content.Intent
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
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
import java.time.LocalDate
import java.time.ZoneId
import cn.wyu.timetable.ui.timetable.TimetablePage
import cn.wyu.timetable.ui.dialog.DialogFrostedColumn
import cn.wyu.timetable.ui.dialog.DialogOrigin
import cn.wyu.timetable.ui.dialog.DialogOriginMotion
import cn.wyu.timetable.ui.dialog.GlassDialog
import cn.wyu.timetable.ui.dialog.setOnDialogClickListener

/** 真实页面与入口坐标、连续切页及转场；同时检查可见性与缓存表单。 */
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
            saved["animationDurationMillis"] = AppCore.prefs.getString("animationDurationMillis")
            AppCore.prefs.animationDurationMillis = 300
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

    @Test fun pausingDuringPageTransitionSettlesTheSelectedPage() {
        select(BottomPillBar.Tab.AGENDA)
        await { (field(activity, "pageTransition") as PageTransitions).isTransitioning }

        backgroundActivity()
        main {
            val transitions = field(activity, "pageTransition") as PageTransitions
            val selected = page(BottomPillBar.Tab.AGENDA)!!
            assertFalse("退后台时结束页面转场", transitions.isTransitioning)
            assertTrue("当前页恢复为完整尺寸", settled(selected))
            assertEquals("只有当前页绘制", listOf(selected), visiblePages())
        }

        foregroundActivity()
        await {
            !(field(activity, "pageTransition") as PageTransitions).isTransitioning &&
                page(BottomPillBar.Tab.AGENDA)?.let(::settled) == true
        }
    }

    @Test fun backgroundReturnKeepsTimetableButtonsOnOneHorizontalCenter() {
        select(BottomPillBar.Tab.TIMETABLE)
        await {
            page(BottomPillBar.Tab.TIMETABLE)?.let(::settled) == true &&
                field(page(BottomPillBar.Tab.TIMETABLE)!!, "appliedSnapshot") != null
        }
        lateinit var table: TimetablePage
        lateinit var returnHolder: View
        lateinit var returnButton: View
        lateinit var refreshButton: View
        main {
            table = page(BottomPillBar.Tab.TIMETABLE) as TimetablePage
            val viewedWeek = field(table, "viewedWeek") as Int
            table.javaClass.getDeclaredField("currentTeachingWeek").apply { isAccessible = true }
                .set(table, viewedWeek + 1)
            table.javaClass.getDeclaredMethod("setFabVisible", Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(table, true, false)
            returnHolder = field(table, "fabHolder") as View
            returnButton = field(table, "fab") as View
            refreshButton = field(table, "refreshAction") as View
        }
        await { returnHolder.visibility == View.VISIBLE && returnHolder.width > 0 && refreshButton.width > 0 }

        fun screenCenterX(view: View): Float {
            val bounds = android.graphics.Rect()
            assertTrue("按钮保持完整可见", view.getGlobalVisibleRect(bounds))
            assertEquals("按钮没有被窗口边界裁切", view.width, bounds.width())
            assertEquals("按钮高度没有被窗口边界裁切", view.height, bounds.height())
            return bounds.exactCenterX()
        }
        fun assertAligned() = main {
            assertEquals("本周容器与刷新按钮共用中心线", screenCenterX(refreshButton), screenCenterX(returnHolder), 1f)
            assertEquals("本周玻璃与容器共用中心线", screenCenterX(returnHolder), screenCenterX(returnButton), 1f)
            val root = field(activity, "rootView") as View
            val rootBounds = android.graphics.Rect()
            val holderBounds = android.graphics.Rect()
            assertTrue(root.getGlobalVisibleRect(rootBounds))
            assertTrue(returnHolder.getGlobalVisibleRect(holderBounds))
            val rightInset = field(activity, "rightInset") as Int
            val params = returnHolder.layoutParams as FrameLayout.LayoutParams
            assertEquals("本周按钮贴合窗口右侧安全边距",
                (rootBounds.right - rightInset - params.rightMargin).toFloat(), holderBounds.right.toFloat(), 1f)
        }

        assertAligned()
        val pull = (field(table, "fabPull\$delegate") as Lazy<*>).value as GlassMaterial.AnchoredPull
        main {
            pull.press()
            pull.pull(Glass.dp(activity, 36).toFloat(), 0f)
            assertTrue("退后台前先建立本周按钮横向位移", returnButton.translationX > 1f)
        }
        backgroundActivity()
        foregroundActivity()
        await {
            val resumed = page(BottomPillBar.Tab.TIMETABLE)
            resumed?.let(::settled) == true && (field(activity, "pageTransition") as PageTransitions).isTransitioning.not()
        }
        main {
            table = page(BottomPillBar.Tab.TIMETABLE) as TimetablePage
            returnHolder = field(table, "fabHolder") as View
            returnButton = field(table, "fab") as View
            refreshButton = field(table, "refreshAction") as View
        }
        await { returnHolder.visibility == View.VISIBLE && returnHolder.width > 0 && refreshButton.width > 0 }
        main {
            assertEquals("恢复后本周按钮横向位移已清零", 0f, returnButton.translationX, .01f)
            assertEquals("恢复后本周容器横向位移已清零", 0f, returnHolder.translationX, .01f)
        }
        assertAligned()
        Thread.sleep(700)
        val screenshot = instrumentation.uiAutomation.takeScreenshot()!!
        java.io.File(activity.getExternalFilesDir(null), "timetable-resume-dock.png").outputStream().use {
            screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        screenshot.recycle()
    }

    @Test fun firstRevealFromUnmeasuredHolderKeepsReturnButtonAtItsAnchor() {
        val size = Glass.dp(activity, 60)
        lateinit var holder: DockActionHost
        lateinit var button: View
        lateinit var motion: DockReturnButtonMotion
        main {
            holder = DockActionHost(activity).apply { visibility = View.GONE }
            button = Glass.dockButton(activity)
            holder.addView(button, FrameLayout.LayoutParams(size, size))
            host.addView(holder, FrameLayout.LayoutParams(size, size, Gravity.BOTTOM or Gravity.END).apply {
                rightMargin = Glass.dp(activity, 12)
                bottomMargin = Glass.dp(activity, 12)
            })
            motion = DockReturnButtonMotion(holder, GlassMaterial.dockActionPull(button))
            motion.setVisible(true, animate = true)
        }
        try {
            await { holder.isLaidOut && button.isLaidOut && holder.width == size && button.width == size }
            Thread.sleep(500)
            main {
                val holderBounds = Rect()
                val buttonBounds = Rect()
                assertTrue("容器完整可见", holder.getGlobalVisibleRect(holderBounds))
                assertTrue("按钮完整可见", button.getGlobalVisibleRect(buttonBounds))
                assertEquals("按钮宽度没有被裁切", button.width, buttonBounds.width())
                assertEquals("按钮与容器保持同一中心线", holderBounds.exactCenterX(), buttonBounds.exactCenterX(), 1f)
                assertEquals("按钮出现后回到锚点", 0f, button.translationX, .01f)
            }
        } finally {
            main { (holder.parent as? ViewGroup)?.removeView(holder) }
        }
    }

    @Test fun timetableButtonReturnsToItsAnchorWhenWindowFocusReturnsWithoutPause() {
        select(BottomPillBar.Tab.TIMETABLE)
        await {
            page(BottomPillBar.Tab.TIMETABLE)?.let(::settled) == true &&
                field(page(BottomPillBar.Tab.TIMETABLE)!!, "appliedSnapshot") != null
        }
        lateinit var table: TimetablePage
        lateinit var returnHolder: View
        lateinit var returnButton: View
        lateinit var refreshButton: View
        lateinit var focusDialog: Dialog
        main {
            table = page(BottomPillBar.Tab.TIMETABLE) as TimetablePage
            val viewedWeek = field(table, "viewedWeek") as Int
            table.javaClass.getDeclaredField("currentTeachingWeek").apply { isAccessible = true }
                .set(table, viewedWeek + 1)
            table.javaClass.getDeclaredMethod("setFabVisible", Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(table, true, false)
            returnHolder = field(table, "fabHolder") as View
            returnButton = field(table, "fab") as View
            refreshButton = field(table, "refreshAction") as View
        }
        await { returnHolder.visibility == View.VISIBLE && returnHolder.width > 0 && refreshButton.width > 0 }
        val pull = (field(table, "fabPull\$delegate") as Lazy<*>).value as GlassMaterial.AnchoredPull
        main {
            focusDialog = Dialog(activity).apply {
                setContentView(TextView(activity).apply { text = "窗口焦点测试" })
                setCancelable(false)
                show()
            }
            dialogs += focusDialog
        }
        await { focusDialog.isShowing && !activity.hasWindowFocus() }
        var lifecycleStage: Stage? = null
        main { lifecycleStage = ActivityLifecycleMonitorRegistry.getInstance().getLifecycleStageOf(activity) }
        assertEquals(Stage.RESUMED, lifecycleStage)
        main {
            pull.press()
            pull.pull(Glass.dp(activity, 36).toFloat(), 0f)
            assertTrue("失焦期间按钮确实产生横向位移", returnButton.translationX > 1f)
            val staleParams = returnHolder.layoutParams as FrameLayout.LayoutParams
            staleParams.rightMargin += Glass.dp(activity, 60)
            returnHolder.layoutParams = staleParams
            focusDialog.dismiss()
        }
        await { activity.hasWindowFocus() && returnButton.translationX == 0f && returnHolder.translationX == 0f &&
            kotlin.math.abs(returnHolder.x - refreshButton.x) < 1f }
        main {
            assertEquals("窗口重新获得焦点后清除按钮横向位移", 0f, returnButton.translationX, .01f)
            assertEquals("窗口重新获得焦点后清除按钮容器横向位移", 0f, returnHolder.translationX, .01f)
            assertEquals("按钮重新对齐刷新入口", refreshButton.x, returnHolder.x, 1f)
            val visibleBounds = android.graphics.Rect()
            assertTrue("窗口重新获得焦点后按钮仍完整可见", returnHolder.getGlobalVisibleRect(visibleBounds))
            assertEquals(returnHolder.width, visibleBounds.width())
        }
    }

    @Test fun pausingDuringMorePageTransitionSettlesTheSelectedSubpage() {
        select(BottomPillBar.Tab.AGENDA)
        await { page(BottomPillBar.Tab.AGENDA)?.let(::settled) == true }
        val more = field(activity, "morePage") as MorePage
        val dock = field(more, "dock") as MoreTabDock
        main { dock.onTab!!(MoreTab.EXAMS) }
        await {
            val entry = (field(more, "entries") as Map<*, *>)[MoreTab.EXAMS] ?: return@await false
            (field(entry, "motion") as DialogOriginMotion).isAnimating
        }

        backgroundActivity()
        main {
            val entries = (field(more, "entries") as Map<*, *>).values
            val entry = (field(more, "entries") as Map<*, *>)[MoreTab.EXAMS]!!
            val selected = field(entry, "view") as View
            assertFalse("退后台时结束更多页子页转场", (field(entry, "motion") as DialogOriginMotion).isAnimating)
            assertTrue("选中子页恢复为完整尺寸", settled(selected))
            assertEquals("只有选中子页绘制", 1, entries.count { (field(it!!, "view") as View).visibility == View.VISIBLE })
        }

        foregroundActivity()
        await {
            val resumedMore = field(activity, "morePage") as MorePage
            val entry = (field(resumedMore, "entries") as Map<*, *>)[MoreTab.EXAMS] ?: return@await false
            !(field(entry, "motion") as DialogOriginMotion).isAnimating && settled(field(entry, "view") as View)
        }
    }

    @Test fun backgroundReturnResetsTheAgendaButtonPull() {
        select(BottomPillBar.Tab.AGENDA)
        await { page(BottomPillBar.Tab.AGENDA)?.let(::settled) == true }
        val more = field(activity, "morePage") as MorePage
        val agenda = more.agenda
        main { more.openAgenda(LocalDate.now(ZoneId.of("Asia/Shanghai")).minusDays(1)) }

        val button = field(agenda, "fab") as View
        val holder = field(agenda, "fabHolder") as View
        val pull = (field(agenda, "fabPull\$delegate") as Lazy<*>).value as GlassMaterial.AnchoredPull
        await { holder.visibility == View.VISIBLE && button.width > 0 && button.height > 0 }
        main {
            pull.press()
            pull.pull(Glass.dp(activity, 36).toFloat(), 0f)
            assertTrue("测试先建立横向拖拽位移", button.translationX > 1f)
        }

        backgroundActivity()
        main {
            assertEquals("退后台清除按钮横向位移", 0f, button.translationX, .01f)
            assertEquals(0f, button.translationY, .01f)
            assertEquals(1f, button.scaleX, .001f)
            assertEquals(1f, button.scaleY, .001f)
        }

        foregroundActivity()
        await { holder.visibility == View.VISIBLE && button.translationX == 0f }
        main {
            assertEquals(0f, button.translationY, .01f)
            assertEquals(1f, button.scaleX, .001f)
            assertEquals(1f, button.scaleY, .001f)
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

    @Test fun theFirstScheduledFrameMovesAndExitStopsAtTheCommonDeadline() {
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
            var finishedFrame = 0
            for (frame in 1..90) {
                motion.doFrame(started + frame * 8_333_333L)
                if (completed) { finishedFrame = frame; break }
            }
            assertTrue(completed)
            assertTrue("120Hz下统一约300ms结算，不因透明度或入口大小改变", finishedFrame in 34..37)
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
            assertEquals("首帧后按真实经过时间结算，卡帧不能延长既定转场时长", 1f, progress, 0f)
            assertFalse(motion.isAnimating)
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

    @Test fun personalizationDurationAppliesToBothDirectionsOfAnAlreadyCreatedMotion() {
        lateinit var view: View
        lateinit var motion: DialogOriginMotion
        main {
            view = View(activity).apply { setBackgroundColor(android.graphics.Color.BLUE) }
            activity.addContentView(view, FrameLayout.LayoutParams(600, 700).apply { leftMargin = 100; topMargin = 300 })
            motion = DialogOriginMotion(view, dock.originFor(BottomPillBar.Tab.SETTINGS))
        }
        await { view.width > 0 }
        try { main {
            for (duration in listOf(100, 500, 150, 450, 200, 400, 250, 350, 300)) {
                AppCore.prefs.animationDurationMillis = duration
                motion.hide()
                assertTrue(motion.enter())
                fun finishFrames(done: () -> Boolean): Int {
                    val started = System.nanoTime()
                    for (frame in 1..90) {
                        motion.doFrame(started + frame * 8_333_333L)
                        if (done()) return frame
                    }
                    return 0
                }
                val expected = duration * 120 / 1000
                val opened = finishFrames { !motion.isAnimating }
                assertTrue("${duration}ms展开遵循新设置：$opened", opened in expected - 2..expected + 1)
                assertEquals(1f, view.alpha, 0f)
                var closed = false
                assertTrue(motion.exit { closed = true })
                val finished = finishFrames { closed }
                assertTrue("${duration}ms收起与展开共用时长：$finished", finished in expected - 2..expected + 1)
                assertEquals(0f, view.alpha, 0f)
            }
        } } finally { main { motion.cancel(); (view.parent as? ViewGroup)?.removeView(view) } }
    }

    private fun settled(view: View) = view.width > 0 && view.alpha == 1f && view.scaleX == 1f && view.scaleY == 1f && view.clipBounds == null
    private fun visiblePages() = (0 until host.childCount).map(host::getChildAt).filter { it.visibility == View.VISIBLE }
    private fun page(tab: BottomPillBar.Tab): View? = field(activity, when(tab) {
        BottomPillBar.Tab.TIMETABLE -> "timetablePage"; BottomPillBar.Tab.AGENDA -> "morePage"; BottomPillBar.Tab.SETTINGS -> "settingsPage"
    }) as? View
    private fun panel(dialog: Dialog) = descendants(dialog.window!!.decorView).filterIsInstance<DialogFrostedColumn>().single().parent as View
    private fun text(dialog: Dialog, value: String) = descendants(dialog.window!!.decorView).filterIsInstance<TextView>().single { it.text.toString() == value }
    private fun select(tab: BottomPillBar.Tab) = main { dock.onTab!!(tab) }
    private fun backgroundActivity() {
        val paused = activity
        main { assertTrue("应用进入后台", paused.moveTaskToBack(true)) }
        await { ActivityLifecycleMonitorRegistry.getInstance().getLifecycleStageOf(paused) != Stage.RESUMED }
    }
    private fun foregroundActivity() {
        instrumentation.targetContext.startActivity(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        await {
            ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>().isNotEmpty()
        }
        main {
            activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>().first()
            host = field(activity, "content") as FrameLayout
            dock = field(activity, "pill") as BottomPillBar
        }
        await { host.width > 0 }
    }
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
