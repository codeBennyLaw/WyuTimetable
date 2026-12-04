package cn.wyu.timetable.ui

import android.content.Intent
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.data.Exam
import cn.wyu.timetable.net.WeekMath
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import cn.wyu.timetable.ui.timetable.TimetablePage
import cn.wyu.timetable.ui.agenda.AgendaPage

/** 在不同窗口规格下运行同一组真实界面断言；不缩放底栏或操作按钮。 */
@RunWith(AndroidJUnit4::class)
class AdaptiveDockLayoutTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
    private val semester = WeekMath.defaultSemesterCode(today)
    private val saved = mutableMapOf<String, String>()
    private var exams = emptyList<Exam>()
    private lateinit var activity: MainActivity
    private lateinit var dock: BottomPillBar
    private lateinit var agenda: AgendaPage

    @Before fun setup() {
        main {
            for (key in listOf("examCheckedDate", "scheduleCheckedDate")) {
                saved[key] = AppCore.prefs.getString(key)
                AppCore.prefs.putString(key, today.toString())
            }
            exams = AppCore.exams.forSemester(semester)
            AppCore.exams.replace(semester, emptyList())
            AgendaPage.discardPrewarm()
        }
        activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        main {
            dock = field(activity, "pill") as BottomPillBar
            dock.onTab!!(BottomPillBar.Tab.AGENDA)
            agenda = field(activity, "agendaPage") as AgendaPage
            agenda.prepareDate(today)
        }
        await { resting(agenda) && holder("addHolder").width > 0 && holder("fabHolder").visibility == View.GONE }
    }

    @After fun cleanup() = main {
        if (::activity.isInitialized) activity.finish()
        AppCore.exams.replace(semester, exams)
        saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
        AgendaPage.discardPrewarm()
    }

    @Test fun addAndTodayShareTheDockBaselineEvenWhenExamsExist() {
        assertAligned(holder("addHolder"))
        addExam()
        await { holder("addHolder").translationY == 0f }
        assertAligned(holder("addHolder"))
        main { agenda.prepareDate(today.plusDays(2)) }
        await { holder("fabHolder").visibility == View.VISIBLE && resting(holder("fabHolder")) &&
            holder("addHolder").translationY == -dp(72).toFloat() }
        assertAligned(holder("fabHolder"))
        main {
            val frames = listOf("fabHolder", "addHolder").map { bounds(holder(it)) }
            assertEquals(dp(72).toFloat(), frames[0].centerY() - frames[1].centerY(), 1f)
            assertTrue(frames.all { it.top >= 0f && it.width() == dp(60).toFloat() })
        }
        val screenshot = instrumentation.uiAutomation.takeScreenshot()!!
        java.io.File(activity.getExternalFilesDir(null), "adaptive-dock-${activity.resources.configuration.screenWidthDp}dp.png")
            .outputStream().use { screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        screenshot.recycle()
        main { AppCore.exams.replace(semester, emptyList()); agenda.refresh() }
        await { holder("addHolder").translationY == -dp(72).toFloat() }
        assertAligned(holder("fabHolder"))
        main { agenda.prepareDate(today) }
        await { holder("fabHolder").visibility == View.GONE && holder("addHolder").translationY == 0f }
        assertAligned(holder("addHolder"))
    }

    @Test fun thisWeekButtonKeepsItsSizeAndTheSameCenterLineAfterTabSwitches() {
        lateinit var table: TimetablePage
        main { dock.onTab!!(BottomPillBar.Tab.TIMETABLE); table = field(activity, "timetablePage") as TimetablePage }
        await { resting(table) && field(table, "appliedSnapshot") != null }
        main {
            TimetablePage::class.java.getDeclaredMethod("setFabVisible", Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(table, true, false)
        }
        val button = field(table, "fabHolder") as View
        await { button.width > 0 && button.visibility == View.VISIBLE }
        assertAligned(button)
        main { dock.onTab!!(BottomPillBar.Tab.SETTINGS) }
        await { (field(activity, "settingsPage") as? View)?.let(::resting) == true }
        main { assertDockLayers() }
        main { dock.onTab!!(BottomPillBar.Tab.AGENDA) }
        await { resting(agenda) }
        assertAligned(holder("addHolder"))
    }

    @Test fun timetableRefreshSharesTheBaselineAndContinuouslyMovesOutOfTheReturnButtonsWay() {
        lateinit var table: TimetablePage
        main { dock.onTab!!(BottomPillBar.Tab.TIMETABLE); table = field(activity, "timetablePage") as TimetablePage }
        await { resting(table) && field(table, "appliedSnapshot") != null }
        val refresh = field(table, "refreshAction") as View
        val back = field(table, "fabHolder") as View
        fun show(value: Boolean, animate: Boolean = true) = main {
            table.javaClass.getDeclaredMethod("setFabVisible", Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(table, value, animate)
        }
        show(false, false)
        assertAligned(refresh)
        main {
            assertEquals((back.layoutParams as FrameLayout.LayoutParams).bottomMargin,
                (refresh.layoutParams as FrameLayout.LayoutParams).bottomMargin)
        }
        val offset = -dp(72).toFloat()
        show(true)
        await { refresh.translationY < 0f && refresh.translationY > offset && field(table, "refreshOffsetAnimator") != null }
        await { refresh.translationY == offset && resting(back) && field(table, "refreshOffsetAnimator") == null }
        assertAligned(back)
        main {
            assertEquals(dp(72).toFloat(), bounds(back).centerY() - bounds(refresh).centerY(), 1f)
            assertEquals(bounds(back).centerX(), bounds(refresh).centerX(), 1f)
            assertEquals("刷新状态留在底栏上方，不跟随按钮上移", 0f,
                refreshFeedbackOf(table).translationY, 0f)
        }
        val image = instrumentation.uiAutomation.takeScreenshot()!!
        java.io.File(activity.getExternalFilesDir(null), "timetable-refresh-raised-${activity.resources.configuration.screenWidthDp}dp.png")
            .outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
        show(false)
        await { refresh.translationY > offset && refresh.translationY < 0f && back.alpha in .15f.. .85f }
        main {
            val current = refresh.translationY
            val returningAlpha = back.alpha
            val returningScale = back.scaleX
            table.javaClass.getDeclaredMethod("setFabVisible", Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(table, true, true)
            assertEquals("反向承接当前姿态", current, refresh.translationY, .1f)
            assertEquals("本周按钮反向时延续透明度", returningAlpha, back.alpha, .001f)
            assertEquals("本周按钮反向时延续尺寸", returningScale, back.scaleX, .001f)
        }
        show(false)
        await { refresh.translationY == 0f && back.visibility == View.GONE && field(table, "refreshOffsetAnimator") == null }
        assertAligned(refresh)
    }

    @Test fun switchingBackDuringTimetableRefreshDoesNotLeaveAddAboveTodaysBaseline() {
        val add = holder("addHolder")
        val back = holder("fabHolder")
        main { agenda.prepareDate(today.plusDays(1)) }
        await { back.visibility == View.VISIBLE && resting(back) && add.translationY == -dp(72).toFloat() &&
            field(agenda, "requestedDay") == null }
        main { agenda.jumpToDate(today) }
        await { agenda.selectedDate() == today && add.translationY > -dp(72) && add.translationY < 0f }
        lateinit var table: TimetablePage
        main {
            dock.onTab!!(BottomPillBar.Tab.TIMETABLE)
            table = field(activity, "timetablePage") as TimetablePage
        }
        await { resting(table) }
        val feedback = refreshFeedbackOf(table)
        main {
            feedback.show("正在更新课表", busy = true)
            dock.onTab!!(BottomPillBar.Tab.AGENDA)
        }
        try {
            await { resting(agenda) && feedback.isShown && back.visibility == View.GONE }
            assertAligned(add)
            main { feedback.show("课表已更新", busy = false, autoDismissMillis = 400L) }
            await { !feedback.isShown }
            assertAligned(add)
        } finally {
            main { feedback.hideImmediately() }
        }
    }

    @Test fun hidingTheTimetableDuringTheMoveSettlesBothActionLayers() {
        lateinit var table: TimetablePage
        main { dock.onTab!!(BottomPillBar.Tab.TIMETABLE); table = field(activity, "timetablePage") as TimetablePage }
        await { resting(table) && field(table, "appliedSnapshot") != null }
        val method = table.javaClass.getDeclaredMethod("setFabVisible", Boolean::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType).apply { isAccessible = true }
        val refresh = field(table, "refreshAction") as View
        main { method.invoke(table, false, false); method.invoke(table, true, true) }
        await { field(table, "refreshOffsetAnimator") != null && refresh.translationY < 0f }
        main {
            table.onHostHidden()
            assertNull(field(table, "refreshOffsetAnimator"))
            assertEquals(-dp(72).toFloat(), refresh.translationY, 0f)
            val back = field(table, "fabHolder") as View
            assertEquals(1f, back.alpha, 0f); assertEquals(1f, back.scaleX, 0f); assertEquals(0f, back.translationY, 0f)
            method.invoke(table, false, false)
        }
        assertAligned(refresh)
    }

    @Test fun systemAnimationsDisabledPlacesRefreshAndReturnButtonsImmediately() {
        val automation = instrumentation.uiAutomation
        fun shell(command: String) = automation.executeShellCommand(command).use {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(it).use { stream -> stream.readBytes() }
        }
        val previous = android.provider.Settings.Global.getString(activity.contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE) ?: "1"
        try {
            shell("settings put global animator_duration_scale 0")
            await { !android.animation.ValueAnimator.areAnimatorsEnabled() }
            main {
                agenda.prepareDate(today.plusDays(2))
                assertEquals(View.VISIBLE, holder("fabHolder").visibility)
                assertEquals(1f, holder("fabHolder").alpha, 0f)
                assertEquals(-dp(72).toFloat(), holder("addHolder").translationY, 0f)
                agenda.prepareDate(today)
                assertEquals(View.GONE, holder("fabHolder").visibility)
                assertEquals(0f, holder("addHolder").translationY, 0f)
            }
            lateinit var table: TimetablePage
            main { dock.onTab!!(BottomPillBar.Tab.TIMETABLE); table = field(activity, "timetablePage") as TimetablePage }
            await { resting(table) && field(table, "appliedSnapshot") != null }
            main {
                val method = table.javaClass.getDeclaredMethod("setFabVisible", Boolean::class.javaPrimitiveType,
                    Boolean::class.javaPrimitiveType).apply { isAccessible = true }
                method.invoke(table, true, true)
                assertNull(field(table, "refreshOffsetAnimator"))
                assertEquals(-dp(72).toFloat(), (field(table, "refreshAction") as View).translationY, 0f)
                val back = field(table, "fabHolder") as View
                assertEquals(View.VISIBLE, back.visibility)
                assertEquals(1f, back.alpha, 0f); assertEquals(1f, back.scaleX, 0f); assertEquals(0f, back.translationY, 0f)
            }
            await { resting(field(table, "fabHolder") as View) }
            main {
                val method = table.javaClass.getDeclaredMethod("setFabVisible", Boolean::class.javaPrimitiveType,
                    Boolean::class.javaPrimitiveType).apply { isAccessible = true }
                method.invoke(table, false, true)
                assertEquals(View.GONE, (field(table, "fabHolder") as View).visibility)
                assertEquals(0f, (field(table, "refreshAction") as View).translationY, 0f)
            }
            assertAligned(field(table, "refreshAction") as View)
        } finally {
            shell("settings put global animator_duration_scale $previous")
            await { android.animation.ValueAnimator.areAnimatorsEnabled() == (previous.toFloatOrNull() != 0f) }
        }
    }

    @Test fun asymmetricSafeAreasAndNavigationInsetsAreAppliedOnceToEveryLayer() {
        val root = field(activity, "rootView") as FrameLayout
        lateinit var original: WindowInsetsCompat
        main { original = ViewCompat.getRootWindowInsets(root)!! }
        try {
            val bars = Insets.of(dp(4), dp(28), dp(12), dp(48))
            main { ViewCompat.dispatchApplyWindowInsets(root, WindowInsetsCompat.Builder(original)
                .setInsets(WindowInsetsCompat.Type.systemBars(), bars).build()) }
            await { (dock.layoutParams as FrameLayout.LayoutParams).bottomMargin == bars.bottom + dp(14) &&
                !root.isLayoutRequested && !agenda.isLayoutRequested }
            assertAligned(holder("addHolder"))
            main {
                val d = bounds(dock)
                val b = bounds(holder("addHolder"))
                assertTrue(d.left >= bars.left)
                assertTrue(b.right <= root.width - bars.right)
                assertEquals(root.height - bars.bottom - dp(40).toFloat(), b.centerY(), 1f)
            }
        } finally {
            main { ViewCompat.dispatchApplyWindowInsets(root, original) }
        }
    }

    @Test fun changingLayoutDirectionKeepsTheDockClearOfTheMirroredActions() {
        val root = field(activity, "rootView") as FrameLayout
        var direction = View.LAYOUT_DIRECTION_LTR
        fun update() = MainActivity::class.java.getDeclaredMethod("updateDockLayout").apply { isAccessible = true }.invoke(activity)
        main { direction = root.layoutDirection; root.layoutDirection = View.LAYOUT_DIRECTION_RTL; update() }
        try {
            await { !root.isLayoutRequested && !agenda.isLayoutRequested &&
                agenda.layoutDirection == View.LAYOUT_DIRECTION_RTL }
            assertAligned(holder("addHolder"))
        } finally {
            main { root.layoutDirection = direction; update() }
        }
    }

    private fun addExam() = main {
        AppCore.exams.replace(semester, listOf(Exam("adaptive-dock-test", semester, "布局测试考试", "期末考试",
            today.plusDays(1).toString(), "09:00", "11:00", "北主楼301", "12")))
        agenda.refresh()
    }

    private fun assertAligned(action: View) {
        await { resting(action) }
        main {
        val d = bounds(dock); val b = bounds(action)
        assertEquals("保留底栏长度", dp(72) * 3, dock.width)
        assertEquals("保留按钮尺寸", dp(60), action.width)
        assertEquals(dp(60), action.height)
        assertEquals("最下方操作按钮与底栏中心对齐", d.centerY(), b.centerY(), 1f)
        assertTrue("原尺寸控件之间必须有间隔：$d / $b", if (action.layoutDirection == View.LAYOUT_DIRECTION_RTL)
            b.right + dp(4) <= d.left + 1f else d.right + dp(4) <= b.left + 1f)
        assertTrue(d.left >= 0f)
        assertTrue(b.right <= activity.window.decorView.width)
        assertDockLayers()
        }
    }

    private fun assertDockLayers() {
        val d = bounds(dock)
        val text = bounds(field(dock, "row") as View)
        assertEquals(d.centerX(), text.centerX(), 1f)
        assertEquals(d.centerY(), text.centerY(), 1f)
        assertEquals(d.centerY(), bounds(dock.capsule).centerY(), 1f)
    }
    private fun holder(name: String) = field(agenda, name) as View
    private fun descendants(view: View): List<View> = listOf(view) + if (view is android.view.ViewGroup)
        (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
    private fun dp(value: Int) = Glass.dp(activity, value)
    private fun bounds(view: View): RectF {
        val pos = IntArray(2); view.getLocationOnScreen(pos)
        return RectF(pos[0].toFloat(), pos[1].toFloat(), (pos[0] + view.width).toFloat(), (pos[1] + view.height).toFloat())
    }
    private fun resting(view: View): Boolean = view.isShown && view.width > 0 && view.alpha == 1f && view.scaleX == 1f &&
        view.scaleY == 1f && view.clipBounds == null && ((view.parent as? View)?.let(::resting) != false)
    private fun field(value: Any, name: String) = value.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(value)
    private fun main(action: () -> Unit) = instrumentation.runOnMainSync(action)
    private fun await(condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 10000
        while (SystemClock.uptimeMillis() < end) { var done = false; main { done = condition() }; if (done) return; Thread.sleep(16) }
        fail("等待自适应底栏布局超时")
    }
}
