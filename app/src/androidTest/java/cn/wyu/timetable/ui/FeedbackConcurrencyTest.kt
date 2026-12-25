package cn.wyu.timetable.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.update.ReleaseUpdates
import cn.wyu.timetable.update.UpdateDownloads
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import cn.wyu.timetable.ui.timetable.TimetablePage
import cn.wyu.timetable.ui.academic.AcademicRecordPage
import cn.wyu.timetable.ui.dialog.GlassDialog
import cn.wyu.timetable.ui.feedback.FeedbackOverlayLayout
import cn.wyu.timetable.ui.feedback.FeedbackMark
import cn.wyu.timetable.ui.feedback.RefreshFeedback
import cn.wyu.timetable.ui.academic.DataValueText
import cn.wyu.timetable.ui.updates.SettingsUpdateActions
import cn.wyu.timetable.ui.updates.UpdateProgressOverlay

/** 只在独立模拟器发布下载状态，不联网、不生成安装包，也不改动用户的教务记录。 */
@RunWith(AndroidJUnit4::class)
class FeedbackConcurrencyTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val saved = mutableMapOf<String, String>()
    private lateinit var activity: MainActivity
    private lateinit var page: TimetablePage
    private lateinit var feedback: RefreshFeedback
    private lateinit var download: UpdateProgressOverlay
    private val update = ReleaseUpdates.Update("9.9.9", "浮窗并行样例", 0L, 0L, "", null)

    @Before fun setup() {
        main {
            for (key in listOf("examCheckedDate", "scheduleCheckedDate", "themeMode")) saved[key] = AppCore.prefs.getString(key)
            val today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString()
            AppCore.prefs.putString("examCheckedDate", today); AppCore.prefs.putString("scheduleCheckedDate", today)
            UpdateDownloads.cancel(); UpdateDownloads.dismiss(instrumentation.targetContext)
        }
        activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        main {
            page = field(activity, "timetablePage") as TimetablePage
            feedback = refreshFeedbackOf(page)
            download = field(activity, "updateProgress") as UpdateProgressOverlay
        }
        await { activity.hasWindowFocus() && field(page, "appliedSnapshot") != null && page.alpha == 1f }
    }

    @After fun cleanup() = main {
        UpdateDownloads.cancel(); UpdateDownloads.dismiss(activity)
        activity.finish()
        saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
        cn.wyu.timetable.TimetableApplication.applyTheme(AppCore.prefs.themeMode)
    }

    @Test fun queuedNotificationsKeepTheOpenFormAndItsNestedDialog() {
        lateinit var form: android.app.Dialog
        lateinit var nested: android.app.Dialog
        lateinit var input: android.widget.EditText
        var dismissed = 0
        main {
            input = android.widget.EditText(activity).apply { setText("尚未保存的内容") }
            form = GlassDialog.show(activity, "编辑内容", content = input, onDismissed = { dismissed++ })
            nested = GlassDialog.show(activity, "选择日期", message = "当前选择", onDismissed = { dismissed++ })
            feedback = RefreshFeedback(activity, field(activity, "scene") as ViewGroup)
            feedback.show("正在更新课表", true)
        }
        await { feedback.isShown && feedback.alpha == 1f }
        main { feedback.show("更新失败", false, success = false, autoDismissMillis = 600) }
        await { feedback.contentDescription == "更新失败" }
        await { !feedback.isShown }
        main {
            assertTrue(form.isShowing)
            assertTrue(nested.isShowing)
            assertEquals(0, dismissed)
            assertEquals("尚未保存的内容", input.text.toString())
            assertSame(nested, GlassDialog.backTarget(activity))
            val panel = field(field(nested, "scene")!!, "panel") as View
            assertEquals("通知切换后表面仍完整显示", 1f, panel.alpha, 0f)
            assertTrue(nested.window!!.decorView.hasWindowFocus())
            GlassDialog.dismiss(nested)
        }
        await { !nested.isShowing }
        main {
            assertTrue(form.isShowing)
            assertSame(form, GlassDialog.backTarget(activity))
            GlassDialog.dismiss(form)
        }
    }

    @Test fun sameAccountLoginFeedbackKeepsDialogsAndLogoutStillClearsThem() {
        lateinit var dialog: android.app.Dialog
        lateinit var input: android.widget.EditText
        // 显式提供界面所属账号，复用生产回调的入口，不读写设备上的账号、密码或 Cookie。
        main {
            activity.refreshAccountViews("feedback-fixture")
            input = android.widget.EditText(activity).apply { setText("尚未保存") }
            dialog = GlassDialog.show(activity, "编辑内容", content = input)
        }
        await { dialog.window!!.decorView.hasWindowFocus() }
        main {
            val notice = RefreshFeedback(activity, field(activity, "scene") as ViewGroup)
            notice.show("登录成功", false)
            activity.refreshAccountViews("feedback-fixture")
            assertTrue("同账号登录结果不能清空弹窗栈", dialog.isShowing)
            assertSame(dialog, GlassDialog.backTarget(activity))
            assertEquals("尚未保存", input.text.toString())
            assertTrue("弹窗表面保持显示", (field(dialog, "scene") as View).isShown)
            activity.refreshAccountViews(null)
            assertFalse("真正退出账号仍关闭旧账号窗口", dialog.isShowing)
        }
    }

    @Test fun refreshResultKeepsTheCancellationConfirmationAndItsChildOpen() {
        val cancellation = cn.wyu.timetable.sync.RefreshCancellation()
        lateinit var confirmation: android.app.Dialog
        lateinit var child: android.app.Dialog
        main { feedback.show("正在更新课表", true, cancelRefresh = cancellation) }
        await { feedback.isShown && feedback.alpha == 1f }
        main {
            (field(feedback, "action") as View).performClick()
            confirmation = field(feedback, "confirmation") as android.app.Dialog
            child = GlassDialog.show(activity, "查看相关内容", message = "不应被通知关闭")
            cancellation.seal()
            feedback.show("课表已更新", false, autoDismissMillis = 600)
        }
        await { feedback.contentDescription == "课表已更新" }
        await { !feedback.isShown }
        main {
            assertTrue("刷新结果不能关闭确认窗口", confirmation.isShowing)
            assertTrue("通知不能级联关闭后来打开的窗口", child.isShowing)
            GlassDialog.dismissAll(activity)
        }
    }

    @Test fun removingTheNotificationKeepsItsConfirmationUsable() {
        val cancellation = cn.wyu.timetable.sync.RefreshCancellation()
        lateinit var confirmation: android.app.Dialog
        main { feedback.show("正在更新课表", true, cancelRefresh = cancellation) }
        await { feedback.isShown && feedback.alpha == 1f }
        main {
            (field(feedback, "action") as View).performClick()
            confirmation = field(feedback, "confirmation") as android.app.Dialog
            (feedback.parent as ViewGroup).removeView(feedback)
        }
        await { confirmation.window!!.decorView.hasWindowFocus() }
        main {
            assertTrue("通知移出宿主不能关闭已打开的确认窗口", confirmation.isShowing)
            descendants(confirmation.window!!.decorView).filterIsInstance<TextView>()
                .single { it.text.toString() == "确认" }.performClick()
            assertTrue("确认仍然只取消原来的刷新任务", cancellation.isCancelled)
        }
        await { !confirmation.isShowing }
        main { assertNull(field(feedback, "confirmation")) }
    }

    @Test fun updateCheckShowsProgressOnlyWhenSlowAndClearsItBeforeTheUpdateDialog() {
        main { (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.SETTINGS) }
        val settings = field(activity, "settingsPage") as SettingsPage
        val button = field(settings, "checkUpdatesButton") as TextView
        val feedback = RefreshFeedback(activity, field(settings, "column") as ViewGroup)
        val queued = java.util.ArrayDeque<Runnable>()
        var result: ReleaseUpdates.Check = ReleaseUpdates.Check.Current
        val actions = SettingsUpdateActions(settings, java.util.concurrent.Executor { queued.add(it) }, { feedback },
            readReleaseNotes = { error("本用例不读取版本日志") }, checkRelease = { result })
        main {
            actions.checkRemoteUpdates(button)
            assertFalse(button.isEnabled)
            assertEquals("检查更新", button.text.toString())
            assertNull(feedback.contentDescription)
            queued.remove().run()
        }
        await { button.isEnabled && feedback.contentDescription == "当前已是最新版本" }
        main { assertFalse(feedbackIndicatorOf(feedback).isSpinning) }
        await { !feedback.isShown }
        main {
            result = ReleaseUpdates.Check.Available(update)
            actions.checkRemoteUpdates(button)
        }
        await { feedback.contentDescription == "正在检查更新" && feedbackIndicatorOf(feedback).isSpinning }
        main { queued.remove().run() }
        await { button.isEnabled && GlassDialog.hasOpenDialogs(activity) && !feedback.isShown }
        main {
            assertEquals("检查更新", button.text.toString())
            GlassDialog.dismissAll(activity)
        }
    }

    @Test fun updateCheckUsesShortFailureAndWarningFeedbackAndReenablesTheButton() {
        main { (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.SETTINGS) }
        val settings = field(activity, "settingsPage") as SettingsPage
        val button = field(settings, "checkUpdatesButton") as TextView
        val feedback = RefreshFeedback(activity, field(settings, "column") as ViewGroup)
        var reason = ReleaseUpdates.CheckFailure.TIMEOUT
        val actions = SettingsUpdateActions(settings, java.util.concurrent.Executor { it.run() }, { feedback },
            readReleaseNotes = { error("本用例不读取版本日志") },
            checkRelease = { ReleaseUpdates.Check.Failed(reason) })

        for ((failure, expectedMark) in listOf(
            ReleaseUpdates.CheckFailure.TIMEOUT to FeedbackMark.FAILURE,
            ReleaseUpdates.CheckFailure.RATE_LIMIT to FeedbackMark.WARNING,
            ReleaseUpdates.CheckFailure.INVALID_METADATA to FeedbackMark.FAILURE,
            ReleaseUpdates.CheckFailure.MISSING_ASSET to FeedbackMark.WARNING
        )) {
            main { reason = failure; actions.checkRemoteUpdates(button) }
            await { button.isEnabled && feedback.isShown && feedback.contentDescription == failure.label }
            main {
                assertEquals("检查更新", button.text.toString())
                assertEquals(failure.label, (field(feedback, "label") as TextView).text.toString())
                assertEquals(expectedMark, feedbackIndicatorOf(feedback).mark)
                assertFalse(GlassDialog.hasOpenDialogs(activity))
                (field(feedback, "hide") as Runnable).run()
            }
            await { !feedback.isShown }
        }
    }

    @Test fun refreshCompletionDoesNotHideOrRestartTheConcurrentDownload() {
        main { feedback.show("正在更新课表", true); publish(UpdateDownloads.State(UpdateDownloads.Stage.DOWNLOADING, update, 20)) }
        await { separated(feedback, download) && download.alpha == 1f && download.translationY == 0f }
        var top = 0; var task: Any? = null
        main {
            assertEquals("下载与刷新提示同时显示时高度一致", feedback.height, download.height)
            top = bounds(feedback).top
            task = field(UpdateDownloads, "generation")
        }
        for (progress in listOf(30, 40, 50, 60, 70)) {
            main { publish(UpdateDownloads.state.copy(progress = progress)) }
            SystemClock.sleep(70)
            main { assertTrue(separated(feedback, download)); assertEquals("进度变化不能累计抬高刷新提示", top, bounds(feedback).top) }
        }
        capture("feedback-parallel-active")
        main { feedback.show("课表已更新", false) }
        await { feedback.visibility == View.GONE }
        main {
            assertEquals(UpdateDownloads.Stage.DOWNLOADING, UpdateDownloads.state.stage)
            assertEquals(70, UpdateDownloads.state.progress); assertEquals(task, field(UpdateDownloads, "generation"))
            assertTrue(download.isShown)
        }
    }

    @Test fun dailyScanUpdatesInPlaceAcrossTabsAndShowsItsWarningBeforeTheNextNotice() {
        val scene = field(activity, "scene") as ViewGroup
        val daily = RefreshFeedback(activity, scene)
        val next = RefreshFeedback(activity, scene)
        val indicator = feedbackIndicatorOf(daily)
        val phases = cn.wyu.timetable.sync.DailyScanPhase.entries
        var reviewReady = false
        main { daily.show(phases.first().progressText, busy = true, updateInPlace = true) }
        await { daily.isShown && daily.alpha == 1f && !daily.isLayoutRequested }
        assertLow(daily)
        main {
            next.show("登录成功", busy = false)
            (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.AGENDA)
        }
        for (phase in phases.drop(1)) {
            main {
                daily.show(phase.progressText, busy = true, updateInPlace = true)
                assertTrue(daily.isShown)
                assertFalse(daily.isHiding)
                assertTrue(indicator.isSpinning)
                assertFalse(indicator.isMorphing)
                assertEquals(phase.progressText, (field(daily, "label") as TextView).text)
                if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
                    assertTrue("日扫描阶段文案有字形过渡", (field(daily, "label") as DataValueText).isTransitioning)
                }
                assertFalse(next.isShown)
            }
        }
        main {
            daily.show("学分检测失败", busy = false, success = false, autoDismissMillis = 600,
                updateInPlace = true, warning = true, afterHidden = { reviewReady = true })
            assertTrue(daily.isShown)
            assertFalse(daily.isHiding)
            assertEquals(FeedbackMark.WARNING, indicator.mark)
            assertEquals(activity.getColor(cn.wyu.timetable.R.color.countdown_next), indicator.statusColor)
            assertEquals("学分检测失败", (field(daily, "label") as TextView).text)
            if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
                assertTrue("完成状态文案有字形过渡", (field(daily, "label") as DataValueText).isTransitioning)
                assertTrue(indicator.isMorphing)
                val animation = field(indicator, "motion") as android.animation.ValueAnimator
                val before = drawIndicatorPixels(indicator)
                animation.currentPlayTime = animation.duration / 3
                val middle = drawIndicatorPixels(indicator)
                animation.end()
                val after = drawIndicatorPixels(indicator)
                assertFalse("中间帧的轮廓与圆弧不同", before.contentEquals(middle))
                assertFalse("中间帧的轮廓与感叹号不同", middle.contentEquals(after))
                assertEquals(1f, indicator.scaleX, 0f)
                assertEquals(1f, indicator.alpha, 0f)
            }
            assertFalse(reviewReady)
        }
        await { !indicator.isSpinning && !indicator.isMorphing }
        await { reviewReady && !daily.isShown && next.isShown }
    }

    @Test fun standaloneRefreshStaysLowAcrossRaisedActionsAndReadingPages() {
        val showReturn = page.javaClass.getDeclaredMethod("setFabVisible", Boolean::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType).apply { isAccessible = true }
        main { showReturn.invoke(page, false, false); feedback.show("正在更新课表", true) }
        await { feedback.isShown && !feedback.isLayoutRequested && feedback.height > 0 }
        assertLow(feedback)
        assertCentered(feedback)
        capture("refresh-low-timetable")
        main { showReturn.invoke(page, true, false) }
        await { !feedback.isLayoutRequested && (field(page, "refreshAction") as View).translationY < 0f }
        assertLow(feedback)
        main { assertTrue("只在实际遮挡时少量横移", kotlin.math.abs(feedback.translationX) <= dp(20)) }
        main { assertFalse(Rect.intersects(bounds(feedback), bounds(field(page, "refreshAction") as View))) }
        capture("refresh-low-timetable-return-visible")
        main { feedback.show("课表已更新", false) }
        await { feedback.visibility == View.GONE }
        lateinit var more: MorePage
        main { (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.AGENDA); more = field(activity, "morePage") as MorePage }
        await { more.alpha == 1f && more.clipBounds == null }
        for (tab in listOf(MoreTab.EXAMS, MoreTab.FITNESS)) {
            main { descendants(more).single { it.contentDescription == "更多：${tab.label}" }.performClick() }
            lateinit var target: AcademicRecordPage
            await { descendants(more).filterIsInstance<AcademicRecordPage>().firstOrNull { it.tab == tab }?.let {
                target = it; field(it, "loading") == false && it.alpha == 1f && it.clipBounds == null
            } == true }
            val local = refreshFeedbackOf(target)
            main { local.show("正在更新${tab.label}", true) }
            await { local.height > 0 && !local.isLayoutRequested }
            assertLow(local)
            if (tab == MoreTab.FITNESS || activity.resources.configuration.screenWidthDp >= 340) assertCentered(local)
            main { descendants(target).filterIsInstance<DockRefreshButton>().filter { it.isShown }.forEach {
                assertFalse("刷新状态横向避让操作列", Rect.intersects(bounds(local), bounds(it)))
            } }
            capture("refresh-low-${tab.name.lowercase()}")
            main { local.show("${tab.label}已更新", false) }
            await { local.visibility == View.GONE }
        }
        main {
            (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.SETTINGS)
            activity.javaClass.getDeclaredMethod("showAcademicFeedback", String::class.java,
                Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType).apply { isAccessible = true }
                .invoke(activity, "正在更新教务信息", true, true)
        }
        val global = field(activity, "academicFeedback") as RefreshFeedback
        await { !more.isShown && global.height > 0 && !global.isLayoutRequested }
        assertLow(global)
        assertCentered(global)
        capture("refresh-low-global")
    }

    @Test fun refreshProgressAndItsCompletionStayVisibleAcrossAllMainAndMoreTabs() {
        main { feedback.show("正在更新课表", true) }
        await { feedback.isShown && feedback.height > 0 && !feedback.isLayoutRequested }
        val host = field(activity, "rootView") as ViewGroup
        main {
            assertSame(host, feedback.parent)
            assertSame("始终采样当前主窗口的页面场景", field(activity, "scene"), field(field(feedback, "material")!!, "customSource"))
        }
        lateinit var more: MorePage
        main { (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.AGENDA); more = field(activity, "morePage") as MorePage }
        await { more.alpha == 1f && more.clipBounds == null }
        for (tab in listOf(MoreTab.EXAMS, MoreTab.FITNESS, MoreTab.AGENDA)) {
            main { descendants(more).single { it.contentDescription == "更多：${tab.label}" }.performClick() }
            await { descendants(more).firstOrNull { it is AcademicRecordPage && it.tab == tab || tab == MoreTab.AGENDA && it === more.agenda }
                ?.let { it.alpha == 1f && it.clipBounds == null } == true }
            main {
                assertSame(host, feedback.parent); assertTrue(feedback.isShown)
                assertEquals("正在更新课表", feedback.contentDescription); assertEquals(1f, feedback.alpha, 0f)
            }
            capture("global-refresh-${tab.name.lowercase()}")
        }
        main { (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.SETTINGS) }
        await { !more.isShown }
        var completedAt = 0L
        main {
            assertTrue(feedback.isShown)
            val finishProgress = checkNotNull(feedback.onHidden)
            feedback.onHidden = {
                finishProgress()
                if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
                    assertTrue(feedbackIndicatorOf(feedback).isMorphing)
                }
                completedAt = SystemClock.uptimeMillis()
            }
            feedback.show("课表已更新", false, autoDismissMillis = 4_000L)
        }
        await { completedAt > 0 && feedback.contentDescription == "课表已更新" }
        // 刻意在结果已停留一段时间后再切页，把切换后的重计时与原定退场区分开。
        SystemClock.sleep(2_000L)
        main { (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.TIMETABLE) }
        await { page.isShown && page.alpha == 1f && feedback.contentDescription == "课表已更新" }
        main { assertTrue(feedback.isShown); assertEquals("课表已更新", feedback.contentDescription) }
        await { feedback.isHiding }
        assertTrue("切页后按结果开始展示时的计时退场", SystemClock.uptimeMillis() - completedAt < 5_500L)
        await { feedback.visibility == View.GONE }
    }

    @Test fun replacementWaitsForThePreviousNoticeToLeaveAndKeepsTheDownload() {
        val next = RefreshFeedback(activity, field(activity, "scene") as ViewGroup)
        val events = mutableListOf<String>()
        main {
            feedback.show("正在更新课表", true)
            publish(UpdateDownloads.State(UpdateDownloads.Stage.DOWNLOADING, update, 42))
            val hidden = feedback.onHidden!!
            feedback.onHidden = {
                assertEquals("旧提示先完全消失", View.GONE, feedback.visibility)
                events += "hidden"
                hidden()
            }
            next.show("正在更新体测", true)
            next.show("体测已更新", false)
            assertEquals("退出前仍展示原提示", "正在更新课表", feedback.contentDescription)
            assertEquals(View.GONE, next.visibility)
        }
        val observer = android.view.ViewTreeObserver.OnPreDrawListener {
            assertFalse("普通提示任何一帧都不叠加", feedback.isShown && next.isShown)
            true
        }
        main { activity.window.decorView.viewTreeObserver.addOnPreDrawListener(observer) }
        try {
            await { next.isShown && next.contentDescription == "体测已更新" && next.alpha == 1f && separated(next, download) }
            main {
                assertEquals(listOf("hidden"), events)
                assertEquals(UpdateDownloads.Stage.DOWNLOADING, UpdateDownloads.state.stage)
                assertEquals(42, UpdateDownloads.state.progress)
            }
            capture("411-feedback-sequential-download")
            await { next.visibility == View.GONE }
            main { assertTrue(download.isShown) }
        } finally { main { activity.window.decorView.viewTreeObserver.removeOnPreDrawListener(observer) } }
    }

    @Test fun oneTimetableFailureProducesOneOwnedResultAndIdenticalNoticesAreCoalesced() {
        lateinit var settings: SettingsPage
        main {
            (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.SETTINGS)
            settings = field(activity, "settingsPage") as SettingsPage
            (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.TIMETABLE)
            page.javaClass.getDeclaredField("manualRefreshSemester").apply { isAccessible = true }.set(page, "fixture")
            feedback.show("正在更新课表", true)
            val callback: (cn.wyu.timetable.sync.SyncEngine.Listener) -> Unit = {
                it.onFailed(cn.wyu.timetable.net.HttpEngine.CONNECTION_MESSAGE)
            }
            AppCore.syncEngine.javaClass.getDeclaredMethod("notifyListeners", kotlin.jvm.functions.Function1::class.java)
                .apply { isAccessible = true }.invoke(AppCore.syncEngine, callback)
            val settingsFeedback = (field(settings, "syncFeedback\$delegate") as Lazy<*>).value as RefreshFeedback
            assertNull("设置监听不重复发出课表刷新结果", settingsFeedback.contentDescription)
        }
        await { feedback.contentDescription == cn.wyu.timetable.net.HttpEngine.CONNECTION_MESSAGE && feedback.alpha == 1f }
        main {
            val indicator = feedbackIndicatorOf(feedback)
            assertEquals(FeedbackMark.FAILURE, indicator.mark)
            assertEquals(activity.getColor(cn.wyu.timetable.R.color.countdown_next), indicator.statusColor)
            val duplicate = RefreshFeedback(activity, field(activity, "scene") as ViewGroup)
            duplicate.show(cn.wyu.timetable.net.HttpEngine.CONNECTION_MESSAGE, false, false)
            assertEquals("重复的同文提示不入场", View.GONE, duplicate.visibility)
            assertEquals(1, descendants(activity.window.decorView).filterIsInstance<RefreshFeedback>().count { it.isShown })
        }
        capture("411-feedback-single-failure")
    }

    @Test fun threeDistinctResultsKeepTheirOrderAndReadableLifetimeAlongsideTheDownload() {
        val scene = field(activity, "scene") as ViewGroup
        val second = RefreshFeedback(activity, scene)
        val third = RefreshFeedback(activity, scene)
        val notices = listOf(feedback, second, third)
        val shown = mutableListOf<String>()
        val appeared = mutableMapOf<String, Long>()
        val hidden = mutableMapOf<String, Long>()
        val observer = android.view.ViewTreeObserver.OnPreDrawListener {
            val visible = notices.filter { it.isShown }
            assertTrue("每一帧只显示一条普通提示", visible.size <= 1)
            visible.forEach { view ->
                val text = view.contentDescription.toString()
                if (text !in appeared) { shown += text; appeared[text] = SystemClock.uptimeMillis() }
            }
            true
        }
        main {
            activity.window.decorView.viewTreeObserver.addOnPreDrawListener(observer)
            publish(UpdateDownloads.State(UpdateDownloads.Stage.DOWNLOADING, update, 42))
            notices.forEachIndexed { index, view ->
                view.show("结果${index + 1}", false)
                val callback = view.onHidden
                // 待显示提示还没有回调，在实际展示后逐条检查停留时长。
                if (callback != null) view.onHidden = { hidden[view.contentDescription.toString()] = SystemClock.uptimeMillis(); callback() }
            }
            assertEquals("第二条排队", View.GONE, second.visibility)
            assertEquals("第三条排队", View.GONE, third.visibility)
        }
        try {
            for ((index, view) in notices.withIndex()) {
                await { view.isShown && view.alpha == 1f && view.contentDescription == "结果${index + 1}" }
                val start = SystemClock.uptimeMillis()
                if (index > 0) main {
                    val callback = view.onHidden!!
                    view.onHidden = { hidden[view.contentDescription.toString()] = SystemClock.uptimeMillis(); callback() }
                }
                await { hidden.containsKey("结果${index + 1}") }
                main {
                    assertTrue("后续到达不能提前顶掉结果", hidden.getValue("结果${index + 1}") - start >= 1600L)
                    assertTrue(download.isShown)
                }
            }
            main { assertEquals(listOf("结果1", "结果2", "结果3"), shown) }
        } finally { main { activity.window.decorView.viewTreeObserver.removeOnPreDrawListener(observer) } }
    }

    @Test fun threeResultsFromTheSameViewAreNotOverwrittenByLaterMessages() {
        main {
            feedback.show("第一次操作完成", false)
            feedback.show("第二次操作完成", false)
            feedback.show("第三次操作完成", false)
        }
        for (text in listOf("第一次操作完成", "第二次操作完成", "第三次操作完成")) {
            await { feedback.isShown && feedback.alpha == 1f && feedback.contentDescription == text }
        }
        await { feedback.visibility == View.GONE }
    }

    @Test fun pendingProgressUsesItsLatestResultWithoutDroppingTheFollowingNotice() {
        val scene = field(activity, "scene") as ViewGroup
        val task = RefreshFeedback(activity, scene)
        val last = RefreshFeedback(activity, scene)
        main {
            feedback.show("前一个操作已完成", false)
            task.show("正在更新体测", true)
            last.show("正在下载", true, autoDismissMillis = 1800L)
            task.show("正在保存体测", true)
            task.show("体测已更新", false)
        }
        await { task.isShown && task.alpha == 1f }
        main {
            assertEquals("合并同一任务的旧进度，保留原排队位置", "体测已更新", task.contentDescription)
            assertEquals("不抢占排在前面的结果", View.GONE, last.visibility)
        }
        await { last.isShown && last.alpha == 1f }
        main { assertEquals("正在下载", last.contentDescription) }
        await { last.visibility == View.GONE }
    }

    @Test fun indefiniteProgressYieldsSoTheThirdNoticeCannotRemainStuckInTheQueue() {
        val scene = field(activity, "scene") as ViewGroup
        val second = RefreshFeedback(activity, scene)
        val third = RefreshFeedback(activity, scene)
        main {
            feedback.show("正在执行第一项", true)
            second.show("正在执行第二项", true)
            third.show("第三项已完成", false)
        }
        await { second.isShown && second.alpha == 1f }
        main { assertEquals(View.GONE, third.visibility) }
        await { third.isShown && third.alpha == 1f }
        main { assertEquals("第三项已完成", third.contentDescription) }
        await { third.visibility == View.GONE }
    }

    private fun assertLow(view: RefreshFeedback) = main {
        assertTrue("单独刷新只留底栏所需间距",
            kotlin.math.abs(lowMargin() - (view.layoutParams as FrameLayout.LayoutParams).bottomMargin) <= 1)
        assertEquals("没有并行提示时不额外抬高", 0f, view.translationY, .1f)
        assertTrue("刷新状态留在窗口内", bounds(view).left >= 0 && bounds(view).right <= activity.resources.displayMetrics.widthPixels)
    }

    private fun assertCentered(view: View) = main {
        assertTrue("没有遮挡时以整个页面为准居中", kotlin.math.abs(bounds(view).centerX() - bounds(view.parent as View).centerX()) <= 1)
    }

    @Test fun cancellingTheDownloadKeepsTheRefreshProgressAndReleasesItsReservedSpace() {
        main { publish(UpdateDownloads.State(UpdateDownloads.Stage.DOWNLOADING, update, 35)); feedback.show("正在更新体测", true) }
        await { separated(feedback, download) }
        main { UpdateDownloads.cancel() }
        await { download.visibility == View.GONE && feedback.overlayOffset == 0f }
        main {
            assertTrue(feedback.isShown); assertTrue(feedbackIndicatorOf(feedback).isSpinning)
            assertEquals("正在更新体测", feedback.contentDescription)
            feedback.show("体测已更新", false)
        }
        await { feedback.visibility == View.GONE }
        main {
            val layout = FeedbackOverlayLayout.of(feedback)
            assertNull("所有提示收起后停止位置协调", field(layout, "observer"))
        }
    }

    @Test fun wrappedErrorAndItsReplacementStayAboveDownloadWhenKeyboardOrThemeChanges() {
        val next = RefreshFeedback(activity, field(activity, "scene") as ViewGroup)
        main {
            feedback.show("考试刷新失败，已保留本地记录；请到设置中重新登录教务系统后重试", false, false)
            feedback.removeCallbacks(field(feedback, "hide") as Runnable)
            publish(UpdateDownloads.State(UpdateDownloads.Stage.DOWNLOADING, update, 60))
        }
        await { separated(feedback, download) }
        main { download.align(field(activity, "bottomInset") as Int, dp(260)) }
        await { separated(feedback, download) && !download.isLayoutRequested }
        for (night in listOf(false, true)) {
            main { AppCore.prefs.themeMode = if (night) "dark" else "light"; activity.applyThemeInPlace(night) }
            await { field(activity, "themeAnimator") == null && separated(feedback, download) }
            capture("feedback-sequential-keyboard-${if (night) "dark" else "light"}")
        }
        main {
            next.show("正在更新教务信息", true)
            // 上面为跨主题检查暂停过自动收起，这里模拟原来的超时退出。
            (field(feedback, "hide") as Runnable).run()
        }
        await { feedback.visibility == View.GONE && separated(next, download) }
        main { assertEquals(UpdateDownloads.Stage.DOWNLOADING, UpdateDownloads.state.stage) }
    }

    @Test fun movingTheTimetableActionAndSwitchingPagesNeverClearsTheDownload() {
        main { feedback.show("正在更新课表", true); publish(UpdateDownloads.State(UpdateDownloads.Stage.DOWNLOADING, update, 42)) }
        await { separated(feedback, download) }
        val method = page.javaClass.getDeclaredMethod("setFabVisible", Boolean::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType).apply { isAccessible = true }
        for (show in listOf(true, false)) {
            main { method.invoke(page, show, true) }
            await { field(page, "refreshOffsetAnimator") == null && separated(feedback, download) }
        }
        lateinit var more: MorePage
        main { (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.AGENDA); more = field(activity, "morePage") as MorePage }
        await { more.alpha == 1f && more.clipBounds == null }
        for (tab in listOf(MoreTab.FITNESS, MoreTab.EXAMS)) {
            main { descendants(more).single { it.contentDescription == "更多：${tab.label}" }.performClick() }
            lateinit var target: AcademicRecordPage
            await {
                descendants(more).filterIsInstance<AcademicRecordPage>().firstOrNull { it.tab == tab }?.let {
                    target = it; field(it, "loading") == false && it.alpha == 1f && it.clipBounds == null
                } == true
            }
            val local = refreshFeedbackOf(target)
            main { local.show("正在更新${tab.label}", true) }
            await { separated(local, download) }
            main {
                assertEquals(UpdateDownloads.Stage.DOWNLOADING, UpdateDownloads.state.stage); assertEquals(42, UpdateDownloads.state.progress)
                descendants(target).filterIsInstance<DockRefreshButton>().filter { it.isShown }.forEach {
                    assertFalse("下载提示不能盖住刷新或排序按钮", Rect.intersects(bounds(download), bounds(it)))
                }
                assertEquals("横向空间足够时不抬高下载提示", lowMargin(), (download.layoutParams as FrameLayout.LayoutParams).bottomMargin)
            }
            capture("feedback-parallel-${tab.name.lowercase()}")
        }
    }

    @Test fun downloadStartsLowAndOnlyNarrowsForAnActualVisibleControl() {
        val method = page.javaClass.getDeclaredMethod("setFabVisible", Boolean::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType).apply { isAccessible = true }
        main {
            method.invoke(page, false, false)
            publish(UpdateDownloads.State(UpdateDownloads.Stage.DOWNLOADING, update, 42))
        }
        await { download.alpha == 1f && download.translationY == 0f && !download.isLayoutRequested }
        main {
            val params = download.layoutParams as FrameLayout.LayoutParams
            assertEquals("默认保持底栏上方常规高度", lowMargin(), params.bottomMargin)
            assertEquals("下载条改为紧凑宽度", minOf(dp(232), (download.parent as View).width - dp(48)), download.width)
        }
        assertCentered(download)
        capture("download-default-low")
        for (rtl in listOf(false, true)) {
            main {
                (field(activity, "rootView") as View).layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
                activity.javaClass.getDeclaredMethod("updateDockLayout").apply { isAccessible = true }.invoke(activity)
                method.invoke(page, true, false)
            }
            await {
                !download.isLayoutRequested && (download.layoutParams as FrameLayout.LayoutParams).let {
                    it.bottomMargin == lowMargin() && descendants(page).filterIsInstance<DockRefreshButton>().filter { control -> control.isShown }
                        .none { control -> Rect.intersects(bounds(download), bounds(control)) }
                }
            }
            main {
                descendants(page).filterIsInstance<DockRefreshButton>().filter { it.isShown }.forEach {
                    assertFalse("下载提示为实际按钮让出横向空间", Rect.intersects(bounds(download), bounds(it)))
                }
                assertTrue("保留可读的下载进度", download.width >= dp(152))
            }
            capture("download-compact-${if (rtl) "rtl" else "ltr"}")
            main { method.invoke(page, false, false) }
            await { !download.isLayoutRequested && (download.layoutParams as FrameLayout.LayoutParams).let {
                download.width == minOf(dp(232), (download.parent as View).width - dp(48)) && it.bottomMargin == lowMargin() &&
                    kotlin.math.abs(bounds(download).centerX() - bounds(download.parent as View).centerX()) <= 1
            } }
        }
    }

    @Test fun compactReadyAndFailedDownloadsKeepTheirTextAndActionsUsable() {
        val method = page.javaClass.getDeclaredMethod("setFabVisible", Boolean::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType).apply { isAccessible = true }
        main { method.invoke(page, true, false) }
        val indicator = feedbackIndicatorOf(download)
        main { publish(UpdateDownloads.State(UpdateDownloads.Stage.DOWNLOADING, update, 75)) }
        await { download.isShown && download.alpha == 1f && indicator.isSpinning && !download.isLayoutRequested }
        for (stage in listOf(UpdateDownloads.Stage.READY, UpdateDownloads.Stage.FAILED)) {
            val mark = if (stage == UpdateDownloads.Stage.READY) FeedbackMark.SUCCESS else FeedbackMark.FAILURE
            val copy = if (stage == UpdateDownloads.Stage.READY) "下载完成" else "下载失败"
            main {
                publish(UpdateDownloads.State(stage, update, 100, autoInstall = false))
                assertEquals(mark, indicator.mark)
                assertEquals(copy, (field(download, "label") as TextView).text.toString())
                if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
                    assertTrue("下载状态文案有字形过渡", (field(download, "label") as DataValueText).isTransitioning)
                }
                if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
                    assertTrue(indicator.isMorphing)
                }
            }
            await { download.isShown && download.alpha == 1f && !indicator.isMorphing && !download.isLayoutRequested }
            main {
                val label = field(download, "label") as TextView
                assertTrue(indicator.isShown)
                assertFalse(indicator.isSpinning)
                assertEquals(mark, indicator.mark)
                assertEquals(copy, label.text.toString())
                val action = field(download, "action") as View
                val close = field(download, "close") as View
                assertEquals(dp(46), download.height)
                assertEquals(download.height, action.height)
                assertEquals(download.height, close.height)
                assertTrue("安装／重试和关闭保持完整触摸尺寸", action.width >= dp(48) && close.width >= dp(48))
                assertTrue("动作出现后进度文字仍能完整阅读", label.width >= kotlin.math.ceil(label.paint.measureText(label.text.toString())).toInt())
                descendants(page).filterIsInstance<DockRefreshButton>().filter { it.isShown }.forEach {
                    assertFalse(Rect.intersects(bounds(download), bounds(it)))
                }
            }
            capture("download-${stage.name.lowercase()}")
        }
        main {
            if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
                publish(UpdateDownloads.State(UpdateDownloads.Stage.DOWNLOADING, update, 20))
                val animation = field(indicator, "motion") as android.animation.ValueAnimator
                animation.currentPlayTime = animation.duration / 2
                val midway = drawIndicatorPixels(indicator)
                publish(UpdateDownloads.State(UpdateDownloads.Stage.READY, update, 100, autoInstall = false))
                assertEquals(FeedbackMark.SUCCESS, indicator.mark)
                assertTrue(indicator.isMorphing)
                assertTrue("新状态从正在显示的笔画继续变形", midway.contentEquals(drawIndicatorPixels(indicator)))
            }
            publish(UpdateDownloads.State(UpdateDownloads.Stage.FAILED, update,
                failure = ReleaseUpdates.DownloadFailure.SPACE))
            assertEquals("存储空间不足", (field(download, "label") as TextView).text.toString())
            assertEquals(FeedbackMark.WARNING, indicator.mark)
        }
    }

    @Test fun agendaAvoidsItsRaisedAddButtonAndSettingsReleasesTheSpace() {
        lateinit var more: MorePage
        main {
            publish(UpdateDownloads.State(UpdateDownloads.Stage.DOWNLOADING, update, 42))
            (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.AGENDA)
            more = field(activity, "morePage") as MorePage
            more.openAgenda(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1))
        }
        await { more.alpha == 1f && more.clipBounds == null && more.agenda.alpha == 1f &&
            !download.isLayoutRequested && !Rect.intersects(bounds(download), bounds(field(more.agenda, "addHolder") as View)) }
        main {
            assertEquals(lowMargin(), (download.layoutParams as FrameLayout.LayoutParams).bottomMargin)
            assertFalse(Rect.intersects(bounds(download), bounds(field(more.agenda, "addHolder") as View)))
        }
        capture("download-agenda-actual-button")
        main { (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.SETTINGS) }
        await {
            !more.isShown && !download.isLayoutRequested && (download.layoutParams as FrameLayout.LayoutParams).let {
                download.width == minOf(dp(232), (download.parent as View).width - dp(48)) && it.bottomMargin == lowMargin() &&
                    kotlin.math.abs(bounds(download).centerX() - bounds(download.parent as View).centerX()) <= 1
            }
        }
        capture("download-settings-default-low")
    }

    private fun lowMargin() = (field(activity, "bottomInset") as Int) + dp(82)

    private fun drawIndicatorPixels(view: View): BooleanArray {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bitmap))
        return BooleanArray(view.width * view.height) { index ->
            android.graphics.Color.alpha(bitmap.getPixel(index % view.width, index / view.width)) >= 128
        }.also { bitmap.recycle() }
    }

    private fun separated(upper: View, lower: View): Boolean = upper.isShown && lower.isShown && upper.width > 0 && lower.height > 0 &&
        !upper.isLayoutRequested && !lower.isLayoutRequested && bounds(upper).bottom <= bounds(lower).top - dp(11)
    private fun bounds(view: View): Rect {
        val point = IntArray(2); view.getLocationOnScreen(point)
        return Rect(point[0], point[1], point[0] + view.width, point[1] + view.height)
    }
    private fun publish(state: UpdateDownloads.State) = UpdateDownloads.javaClass.getDeclaredMethod("publish", UpdateDownloads.State::class.java)
        .apply { isAccessible = true }.invoke(UpdateDownloads, state)
    private fun capture(name: String) {
        instrumentation.waitForIdleSync(); SystemClock.sleep(100)
        val image = instrumentation.uiAutomation.takeScreenshot()!!
        java.io.File(activity.getExternalFilesDir(null), "$name-${activity.resources.configuration.screenWidthDp}dp.png")
            .outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }; image.recycle()
    }
    private fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup)
        (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
    private fun field(target: Any, name: String) = target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)
    private fun dp(value: Int) = Glass.dp(activity, value)
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun await(check: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 12_000
        while (SystemClock.uptimeMillis() < end) { var ready = false; main { ready = check() }; if (ready) return; SystemClock.sleep(25) }
        fail("等待并行提示状态超时")
    }
}
