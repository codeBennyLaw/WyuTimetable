package cn.wyu.timetable.ui

import android.app.Dialog
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.TimetableApplication
import cn.wyu.timetable.data.Exam
import cn.wyu.timetable.sync.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.lang.ref.WeakReference
import java.time.LocalDate
import java.time.ZoneId

/** 仅在测试模拟器运行：保存并恢复检查标记，不访问教务网络、不修改课程和考试。 */
@RunWith(AndroidJUnit4::class)
class StartupChangesDialogTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MainActivity
    private val saved = mutableMapOf<String, String>()
    private val today = LocalDate.now(ZoneId.of("Asia/Shanghai")).toString()
    private val schedule = ScheduleChangeSnapshot("209901", "测试学期", "new-schedule", listOf("变更：课程教室 A101 → A102"))
    private val exam = Exam("fixture", "209901", "数据库考试", "期末考试", "2099-12-01", "08:15", "09:50", "A101")
    private val exams = ExamChangeSnapshot("209901", "new-exams", listOf(exam), ExamChanges(listOf(exam), emptyList(), emptyList()))
    private val changes = StartupChanges(schedule, exams)

    @Before fun setUp() {
        main {
            listOf("examCheckedDate", "scheduleCheckedDate", "ignoredSchedule:209901", "ignoredExams:209901",
                "themeMode", "appFontPercent").forEach { saved[it] = AppCore.prefs.getString(it) }
            AppCore.prefs.putString("examCheckedDate", today)
            AppCore.prefs.putString("scheduleCheckedDate", today)
        }
        launch()
    }

    @After fun tearDown() = main {
        GlassDialog.dismissAll(activity)
        activity.finish()
        saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
        TimetableApplication.applyTheme(AppCore.prefs.themeMode)
    }

    @Test fun combinedResultWaitsForOpenFormThenIgnoresBothWithoutAnotherPopup() {
        lateinit var form: Dialog
        main {
            form = GlassDialog.show(activity, "正在填写", message = "尚未完成的表单", positive = "完成", negative = null)
            MainActivity::class.java.getDeclaredMethod("presentStartupChanges", StartupChanges::class.java, String::class.java)
                .apply { isAccessible = true }.invoke(activity, changes, today)
            assertEquals(1, dialogs().size)
            assertNull(text(form, "教务安排有变化"))
            GlassDialog.dismiss(form)
        }
        await { !form.isShowing && dialogs().size == 1 && resting(dialogs().single()) }
        capture("3.2.2-startup-combined")
        main {
            val dialog = dialogs().single()
            assertNotNull(text(dialog, "教务安排有变化"))
            assertNotNull(text(dialog, "课表课程 · 1 项变化"))
            assertNotNull(text(dialog, "考试安排 · 1 项变化"))
            @Suppress("DEPRECATION")
            dialog.onBackPressed()
            assertTrue("系统返回不可误取消这轮确认", dialog.isShowing)
            text(dialog, "忽略")!!.performClick()
            assertEquals(schedule.fingerprint, AppCore.prefs.getString("ignoredSchedule:209901"))
            assertEquals(exams.fingerprint, AppCore.prefs.getString("ignoredExams:209901"))
            assertEquals(today, AppCore.prefs.getString("examCheckedDate"))
            assertEquals(today, AppCore.prefs.getString("scheduleCheckedDate"))
        }
        await { dialogs().isEmpty() }
        instrumentation.waitForIdleSync()
        main { assertTrue("忽略后不再补弹另一类变化", dialogs().isEmpty()) }
    }

    @Test fun busyRefreshKeepsTheCombinedPromptAndAcceptedUpdateRunsOnlyOnce() {
        var calls = 0
        var accepts = false
        lateinit var dialog: Dialog
        main { dialog = StartupChangesDialog.show(activity, changes, { calls++; accepts }, { fail("不应触发忽略") }) }
        await { resting(dialog) }
        main {
            text(dialog, "全部更新")!!.performClick()
            assertTrue("已有同步任务时仍保留检查结果", dialog.isShowing)
            assertEquals(1, calls)
            accepts = true
            text(dialog, "全部更新")!!.performClick()
            text(dialog, "全部更新")!!.performClick()
            assertEquals("被接受后连续点按不重复更新", 2, calls)
        }
        await { !dialog.isShowing }
        main { assertTrue(dialogs().isEmpty()) }
    }

    @Test fun aSingleChangedCategoryKeepsItsOwnTitleAndActions() {
        for ((result, title, heading) in listOf(
            Triple(StartupChanges(schedule, null), "课表安排有变化", "课表课程 · 1 项变化"),
            Triple(StartupChanges(null, exams), "考试安排有变化", "考试安排 · 1 项变化"))) {
            lateinit var dialog: Dialog
            var updates = 0
            main { dialog = StartupChangesDialog.show(activity, result, { updates++; true }, {}) }
            await { resting(dialog) }
            main {
                assertEquals(1, dialogs().size)
                assertNotNull(text(dialog, title))
                assertNotNull(text(dialog, heading))
                assertNull(text(dialog, "全部更新"))
                text(dialog, "更新")!!.performClick()
                assertEquals(1, updates)
            }
            await { !dialog.isShowing }
        }
    }

    @Test fun longSectionsScrollTogetherAndActionsFitNarrowScreensAndLargeText() {
        val longChanges = StartupChanges(schedule.copy(lines = (1..18).map { "变更：课程 $it 的教师或教室已调整" }),
            exams.copy(changes = ExamChanges((1..18).map { exam.copy(id = "fixture-$it", name = "考试 $it") }, emptyList(), emptyList())))
        for ((theme, font) in listOf("light" to 100, "dark" to 150)) {
            main {
                activity.finish()
                AppCore.prefs.themeMode = theme
                AppCore.prefs.appFontPercent = font
                TimetableApplication.applyTheme(theme)
            }
            launch()
            lateinit var dialog: Dialog
            main { dialog = StartupChangesDialog.show(activity, longChanges, { true }, {}) }
            await { resting(dialog) }
            main {
                val views = descendants(dialog.window!!.decorView)
                val scroll = views.filterIsInstance<ScrollView>().single()
                assertTrue("长结果初始就能滚动", scroll.canScrollVertically(1))
                assertEquals(0, scroll.scrollY)
                assertEquals(2, views.filterIsInstance<TextView>().count { androidx.core.view.ViewCompat.isAccessibilityHeading(it) })
                assertEquals(2, views.filterIsInstance<TextView>().count { it.text.toString() == "另有 6 项变化" })
                val update = text(dialog, "全部更新")!!
                val ignore = text(dialog, "忽略")!!
                assertTrue(ignore.left >= 0)
                assertTrue("操作按钮不能超出弹窗", update.right <= (update.parent as View).width)
                assertTrue(ignore.right <= update.left)
            }
            capture("3.2.2-startup-$theme-$font")
            main { descendants(dialog.window!!.decorView).filterIsInstance<ScrollView>().single().fullScroll(View.FOCUS_DOWN) }
            await {
                val scroll = descendants(dialog.window!!.decorView).filterIsInstance<ScrollView>().single()
                scroll.canScrollVertically(-1) && !scroll.canScrollVertically(1)
            }
            main {
                val scroll = descendants(dialog.window!!.decorView).filterIsInstance<ScrollView>().single()
                assertTrue(scroll.canScrollVertically(-1))
                assertFalse(scroll.canScrollVertically(1))
                text(dialog, "忽略")!!.performClick()
            }
            await { !dialog.isShowing }
        }
    }

    private fun launch() {
        activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
    }
    private fun resting(dialog: Dialog): Boolean {
        val column = descendants(dialog.window!!.decorView).filterIsInstance<DialogFrostedColumn>().single()
        val panel = column.parent as View
        return panel.width > 0 && panel.alpha >= .999f && kotlin.math.abs(panel.scaleX - 1f) < .001f
    }
    private fun text(dialog: Dialog, label: String) = descendants(dialog.window!!.decorView)
        .filterIsInstance<TextView>().firstOrNull { it.text.toString() == label }
    private fun descendants(root: View): List<View> = listOf(root) + if (root is ViewGroup)
        (0 until root.childCount).flatMap { descendants(root.getChildAt(it)) } else emptyList()
    private fun dialogs(): List<Dialog> {
        @Suppress("UNCHECKED_CAST") val refs = GlassDialog::class.java.getDeclaredField("openDialogs")
            .apply { isAccessible = true }.get(GlassDialog) as List<WeakReference<Dialog>>
        return refs.mapNotNull { it.get()?.takeIf(Dialog::isShowing) }
    }
    private fun capture(name: String) {
        val bitmap = instrumentation.uiAutomation.takeScreenshot()!!
        File(instrumentation.targetContext.getExternalFilesDir(null), "$name.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }
    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 8_000
        while (SystemClock.uptimeMillis() < deadline) {
            var ready = false
            main { ready = condition() }
            if (ready) return
            Thread.sleep(30)
        }
        fail("等待教务变化弹窗超时")
    }
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
}
