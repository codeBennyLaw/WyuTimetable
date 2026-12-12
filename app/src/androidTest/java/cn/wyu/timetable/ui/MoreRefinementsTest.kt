package cn.wyu.timetable.ui

import android.app.Dialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ListView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.R
import cn.wyu.timetable.data.SemesterInfo
import cn.wyu.timetable.sync.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import cn.wyu.timetable.ui.timetable.TimetablePage
import cn.wyu.timetable.ui.academic.AcademicRecordPage
import cn.wyu.timetable.ui.dialog.DialogFrostedColumn
import cn.wyu.timetable.ui.dialog.GlassDialog
import cn.wyu.timetable.ui.settings.SemesterTimetableList

@RunWith(AndroidJUnit4::class)
class MoreRefinementsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MainActivity
    private val saved = mutableMapOf<String, String>()
    private var originalScene: ViewGroup? = null
    @Before fun setup() {
        main {
            listOf("examCheckedDate", "scheduleCheckedDate", "themeMode", "appFontPercent").forEach { saved[it] = AppCore.prefs.getString(it) }
            val today = LocalDate.now(ZoneId.of("Asia/Shanghai")).toString()
            AppCore.prefs.putString("examCheckedDate", today); AppCore.prefs.putString("scheduleCheckedDate", today)
            AppCore.prefs.themeMode = "light"; AppCore.prefs.appFontPercent = 100
            cn.wyu.timetable.TimetableApplication.applyTheme("light")
        }
        activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        await { activity.hasWindowFocus() }
        main { originalScene = Glass.scene() }
    }
    @After fun cleanup() = main {
        GlassDialog.dismissAll(activity); originalScene?.let(Glass::setScene); activity.finish()
        saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
        cn.wyu.timetable.TimetableApplication.applyTheme(AppCore.prefs.themeMode)
    }

    @Test fun settingsSemesterSectionIsExpandedByDefaultAndItsOnlyActionSharesTheTitleRow() {
        main { (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.SETTINGS) }
        val settings = field(activity, "settingsPage") as SettingsPage
        val semesterBox = field(settings, "semesterBox") as SemesterTimetableList
        await { settled(settings) && semesterBox.childCount > 0 }
        val current = SemesterInfo("202601", "2026-2027学年第一学期", true, 8, 0)
        val previous = SemesterInfo("202502", "2025-2026学年第二学期", true, 4, 0)
        main { semesterBox.render(listOf(current, previous), signedIn = true) }
        await { descendants(settings).filterIsInstance<TextView>().any { it.text == "课表" && it.width > 0 } }
        main {
            assertTrue(descendants(settings).none { it.contentDescription == "学期课表，已收起" })
            val header = descendants(settings).single { it.contentDescription == "学期课表，已展开" }
            val button = texts(settings).single { it.contentDescription == "课表：${current.label}" }
            val title = texts(settings).single { it.text == "2026-2027学年第一学期" }
            val a = IntArray(2); val b = IntArray(2); title.getLocationOnScreen(a); button.getLocationOnScreen(b)
            assertTrue(a[0] + title.width <= b[0]); assertTrue(a[1] < b[1] + button.height && b[1] < a[1] + title.height)
            assertTrue(texts(semesterBox).none { it.text.contains("刷新") || it.text == "查看课表" })
            val originalRows = (0 until semesterBox.childCount).map(semesterBox::getChildAt)
            semesterBox.render(listOf(current.copy(courseCount = 9), previous), signedIn = true)
            originalRows.forEachIndexed { index, original -> assertSame(original, semesterBox.getChildAt(index)) }
            assertSame(button, texts(settings).single { it.contentDescription == "课表：${current.label}" })
            assertTrue(texts(semesterBox).any { it.text == "共 9 门" })
            assertTrue(texts(semesterBox).any { it.text == "共 4 门" })
            header.performClick()
        }
        await { !semesterBox.isShown }
        main { descendants(settings).single { it.contentDescription == "学期课表，已收起" }.performClick() }
        await { semesterBox.isShown && (semesterBox.parent as View).layoutParams.height == ViewGroup.LayoutParams.WRAP_CONTENT && semesterBox.height > 0 }
        capture("next-settings-light")
    }

    @Test fun settingsRestoreExpandedSectionsTogetherWithTheScrollAnchor() {
        main { (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.SETTINGS) }
        val settings = field(activity, "settingsPage") as SettingsPage
        await { settled(settings) }
        fun heading(page: SettingsPage, name: String) = descendants(page).single { it.contentDescription == name }
        main {
            heading(settings, "学期课表，已展开").performClick()
            heading(settings, "系统通知，已收起").performClick()
            heading(settings, "胶囊提示，已收起").performClick()
            heading(settings, "个性化，已收起").performClick()
        }
        val appearance = heading(settings, "个性化，已展开")
        await { appearance.top >= 0 && ((appearance.parent as ViewGroup).getChildAt(1)).layoutParams.height == -2 }
        var anchor = 0
        var offset = 0
        main {
            val target = (heading(settings, "胶囊提示，已展开").parent as View)
            settings.scrollTo(0, target.top + Glass.dp(activity, 15))
            val state = settings.saveState()
            anchor = state.getInt("anchor"); offset = state.getInt("offset")
        }
        val original = activity
        main { original.recreate() }
        lateinit var restored: SettingsPage
        await {
            val resumed = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>().firstOrNull { it !== original } ?: return@await false
            activity = resumed
            restored = field(activity, "settingsPage") as? SettingsPage ?: return@await false
            settled(restored) && restored.scrollY > 0 && field(restored, "pendingScrollAnchor") == null
        }
        main {
            assertTrue(heading(restored, "学期课表，已收起").isShown)
            assertTrue(heading(restored, "系统通知，已展开").isShown)
            assertTrue(heading(restored, "胶囊提示，已展开").isShown)
            assertTrue(heading(restored, "个性化，已展开").isShown)
            val state = restored.saveState()
            assertEquals(anchor, state.getInt("anchor")); assertEquals(offset, state.getInt("offset"))
        }
    }

    @Test fun timetableRefreshSharesTheDockBaselineAndUsesTransientFeedbackWithoutOpeningADialog() {
        val page = field(activity, "timetablePage") as TimetablePage
        await { settled(page) && (field(page, "refreshAction") as View).width > 0 }
        main {
            val refresh = field(page, "refreshAction") as View; val today = field(page, "fabHolder") as View
            val first = today.layoutParams as FrameLayout.LayoutParams
            val second = refresh.layoutParams as FrameLayout.LayoutParams
            assertEquals(first.rightMargin, second.rightMargin)
            assertEquals(first.bottomMargin, second.bottomMargin)
            assertEquals(0f, refresh.translationY, 0f)
            assertEquals(Glass.dp(activity, 60), refresh.width)
            if (AppCore.account.get() == null) descendants(refresh).single { it.contentDescription == "刷新课表" }.performClick()
            else refreshFeedbackOf(page).show("课表已更新", false)
        }
        val feedback = refreshFeedbackOf(page)
        await { feedback.isShown && feedback.height > 0 && !feedback.isLayoutRequested }
        main {
            val glass = field(feedback, "material") as View
            assertEquals(feedback.width, glass.measuredWidth); assertEquals(feedback.height, glass.measuredHeight)
        }
        main { assertFalse(GlassDialog.hasOpenDialogs(activity)) }
        capture("next-timetable-refresh-light")
        main { feedback.show("正在更新课表", true) }
        await { feedbackIndicatorOf(feedback).isSpinning && !feedback.isLayoutRequested }
        instrumentation.waitForIdleSync(); SystemClock.sleep(70)
        capture("next-refresh-progress-light")
        main { feedback.show("课表已更新", false) }
        await { feedbackIndicatorOf(feedback).mark != null && !feedbackIndicatorOf(feedback).isSpinning && !feedback.isLayoutRequested }
        instrumentation.waitForIdleSync(); SystemClock.sleep(70)
        capture("next-refresh-completed-light")
        await { !feedback.isShown }
    }

    @Test fun moreExtendsBehindTheStatusBarButKeepsItsDockAndInitialContentSafe() {
        main { (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.AGENDA) }
        val more = field(activity, "morePage") as MorePage
        await { settled(more) }
        main { texts(more).single { it.contentDescription == "更多：考试" }.performClick() }
        await { descendants(more).filterIsInstance<AcademicRecordPage>().any { settled(it) } }
        main {
            val inset = field(activity, "topInset") as Int
            assertEquals(0, (more.layoutParams as FrameLayout.LayoutParams).topMargin)
            val dock = field(more, "dock") as View
            assertEquals(inset + Glass.dp(activity, 8), dock.top)
            val list = descendants(more).filterIsInstance<ListView>().single()
            assertEquals(0, list.top); assertEquals(inset + Glass.dp(activity, 64), list.paddingTop)
            val content = field(more, "source") as View; assertEquals(0, content.top)
        }
        capture("next-more-statusbar-light")
    }

    @Test fun lightThemeTextTagsAndCourseCardsHaveReadableContrast() {
        main {
            val config = android.content.res.Configuration(activity.resources.configuration).apply {
                uiMode = (uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK.inv()) or android.content.res.Configuration.UI_MODE_NIGHT_NO
            }
            val context = activity.createConfigurationContext(config)
            val bg = context.getColor(R.color.app_bg)
            val surface = ColorUtils.compositeColors(context.getColor(R.color.surface), bg)
            for (id in listOf(R.color.on_surface, R.color.on_surface_muted, R.color.accent))
                assertTrue("正文和控件文字对比", ColorUtils.calculateContrast(context.getColor(id), surface) >= 4.5)
            val field = context.getColor(R.color.field_fill)
            assertTrue("浅色输入提示清晰", ColorUtils.calculateContrast(context.getColor(R.color.on_surface_muted), field) >= 4.5)
            assertTrue("日期和列表当前选项清晰", ColorUtils.calculateContrast(
                context.getColor(R.color.dialog_selection_text), context.getColor(R.color.dialog_selection_fill)) >= 4.5)
            assertTrue("卡片外沿比正文分隔线更清楚",
                ColorUtils.calculateContrast(context.getColor(R.color.card_outline), bg) >
                    ColorUtils.calculateContrast(context.getColor(R.color.card_divider), surface))
            val states = listOf(R.color.countdown_live to R.color.agenda_active_panel,
                R.color.accent to R.color.agenda_upcoming_panel, R.color.on_surface_muted to R.color.agenda_completed_panel)
            states.forEach { (foreground, fill) ->
                assertTrue("日程状态保留正文对比", ColorUtils.calculateContrast(
                    context.getColor(foreground), context.getColor(fill)) >= 4.5)
            }
            for (id in listOf(R.color.countdown_live, R.color.countdown_next, R.color.countdown_holiday)) {
                val color = context.getColor(id)
                val tag = ColorUtils.compositeColors(ColorUtils.setAlphaComponent(color, 44), surface)
                assertTrue("教务状态在标签底色上清晰", ColorUtils.calculateContrast(color, tag) >= 4.5)
            }
            val colors = listOf(R.color.course_1, R.color.course_2, R.color.course_3, R.color.course_4, R.color.course_5,
                R.color.course_6, R.color.course_7, R.color.course_8, R.color.course_9, R.color.course_10, R.color.course_11, R.color.course_12)
            colors.forEach { id ->
                val color = context.getColor(id)
                val tag = ColorUtils.compositeColors(ColorUtils.setAlphaComponent(color, 44), surface)
                assertTrue("标签文字 ${context.resources.getResourceEntryName(id)}", ColorUtils.calculateContrast(color, tag) >= 4.5)
                assertTrue("课程白字 ${context.resources.getResourceEntryName(id)}", ColorUtils.calculateContrast(Color.WHITE, color) >= 4.5)
            }
            assertNotEquals(bg, surface)
        }
    }

    @Test fun unifiedChangeWindowContainsGradesAndFitnessWithCourseAndExamChanges() {
        val grade = AcademicChangeSnapshot("demo", "GRADES", null, "", listOf("新增：操作系统 · 总评 86", "移除：课程样例"), "grades")
        val fitness = AcademicChangeSnapshot("demo", "FITNESS", null, "", listOf("变更：1000米跑 4′20″ → 4′10″"), "fitness")
        val exam = cn.wyu.timetable.data.Exam("demo-exam", "202601", "数据库系统", "期末考试", "2026-12-12", "09:00", "11:00", "北主楼401")
        val exams = ExamChangeSnapshot("202601", "exams", listOf(exam), ExamChanges(listOf(exam), emptyList(), emptyList()))
        lateinit var dialog: Dialog
        main {
            dialog = StartupChangesDialog.show(activity, StartupChanges(
                ScheduleChangeSnapshot("202601", "本学期", "s", listOf("变更：课程教室")), exams, listOf(grade, fitness)), { true }, {})
        }
        await { descendants(dialog.window!!.decorView).filterIsInstance<DialogFrostedColumn>().firstOrNull()?.parent?.let { settled(it as View) } == true }
        main {
            val labels = texts(dialog.window!!.decorView).map { it.text.toString() }
            assertTrue(labels.contains("教务信息有变化")); assertTrue(labels.contains("考试成绩 · 2 项变化")); assertTrue(labels.contains("体测 · 1 项变化"))
            assertTrue(labels.contains("考试安排 · 1 项变化"))
            assertTrue(labels.any { it.contains("1000米跑") }); assertTrue(labels.contains("全部更新"))
        }
        capture("next-unified-changes-light")
    }

    private fun capture(name: String) {
        val image = instrumentation.uiAutomation.takeScreenshot()!!
        java.io.File(activity.getExternalFilesDir(null), "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }; image.recycle()
    }
    private fun field(target: Any, name: String) = target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)
    private fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
    private fun texts(view: View) = descendants(view).filterIsInstance<TextView>()
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun settled(view: View) = view.width > 0 && view.alpha == 1f && view.clipBounds == null
    private fun await(check: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 12_000
        while (SystemClock.uptimeMillis() < end) { var done = false; main { done = check() }; if (done) return; SystemClock.sleep(25) }
        fail("验收等待超时")
    }
}
