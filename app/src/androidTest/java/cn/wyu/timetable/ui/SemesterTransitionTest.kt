package cn.wyu.timetable.ui

import android.app.Dialog
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.Course
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.data.SemesterInfo
import cn.wyu.timetable.data.StoredCourse
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.ref.WeakReference
import java.time.LocalDate
import java.time.ZoneId

/** 通过真实学期列表切换，检查画面方向、周次恢复及并发刷新后的最终数据。 */
@RunWith(AndroidJUnit4::class)
class SemesterTransitionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private lateinit var activity: MainActivity
    private lateinit var page: TimetablePage
    private val codes = listOf("999801", "999802", "999901")
    private val saved = mutableMapOf<String, String>()
    private lateinit var animationScale: String
    private val movements = mutableListOf<Triple<String, Float, Float>>()
    private val observer = ViewTreeObserver.OnPreDrawListener {
        val overlay = field(page, "semesterOverlay") as? View
        if (overlay != null) movements += Triple(field(page, "displayedSemester") as String,
            (field(page, "column") as View).translationX, overlay.alpha)
        true
    }

    @Before fun setUp() {
        animationScale = shell("settings get global animator_duration_scale").trim()
        shell("settings put global animator_duration_scale 1.0")
        main {
            (listOf("selectedSemester", "examCheckedDate", "scheduleCheckedDate", "reminderEnabled",
                "examReminderEnabled") + codes.map { "lastWeek:$it" }).forEach { saved[it] = AppCore.prefs.getString(it) }
            listOf("examCheckedDate", "scheduleCheckedDate").forEach {
                AppCore.prefs.putString(it, LocalDate.now(ZoneId.of("Asia/Shanghai")).toString())
            }
            AppCore.prefs.reminderEnabled = false
            AppCore.prefs.examReminderEnabled = false
            codes.forEachIndexed { index, code ->
                assertTrue("使用独立的测试学期", AppCore.courses.semesterLabel(code) == null)
                val week = index + 2
                val monday = LocalDate.of(2098, 9, 1).plusWeeks(index.toLong())
                AppCore.courses.upsertSemester(SemesterInfo(code, "过渡测试学期${index + 1}", true, 1, 0))
                AppCore.courses.insert(StoredCourse(semester = code, week = week, dayOfWeek = 1,
                    periodStart = 1, periodEnd = 2, periods = setOf(1, 2), name = "过渡测试课程${index + 1}",
                    date = monday.toString(), startTime = "08:15", endTime = "09:50"))
                AppCore.courses.saveWeekDates(code, week, (1..7).map { it to monday.plusDays((it - 1).toLong()).toString() })
                AppCore.prefs.setLastWeek(code, week)
            }
            AppCore.prefs.selectedSemester = codes[0]
        }
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        main { page = field(activity, "timetablePage") as TimetablePage }
        await { field(page, "displayedSemester") == codes[0] }
        main {
            // 与 Activity 的数据回调一样再次刷新，确保动画不依赖某次过期的请求。
            page.onDataChanged = { page.refresh(recenter = false) }
            page.viewTreeObserver.addOnPreDrawListener(observer)
        }
    }

    @After fun tearDown() {
        main {
            dialogs().forEach { it.dismiss() }
            if (::page.isInitialized && page.viewTreeObserver.isAlive) page.viewTreeObserver.removeOnPreDrawListener(observer)
            if (::activity.isInitialized) activity.finish()
            codes.forEach {
                AppCore.courses.deleteSemesterCourses(it)
                AppCore.db.writableDatabase.delete("week_dates", "semester = ?", arrayOf(it))
            }
            AppCore.courses.deleteSemesters(codes)
            saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
        }
        shell(if (animationScale == "null") "settings delete global animator_duration_scale"
            else "settings put global animator_duration_scale $animationScale")
    }

    @Test fun pickerMovesNewerAndOlderSemestersInOppositeDirectionsAndKeepsTheirSavedWeeks() {
        main { (field(page, "semesterChip") as View).performClick() }
        await { dialogs().lastOrNull()?.window?.decorView?.let { text(it, "过渡测试学期2") } != null }
        main { text(dialogs().last().window!!.decorView, "过渡测试学期2")!!.performClick() }
        awaitSettled(1)
        main {
            assertTrue("较新学期从右侧轻移进入", movements.any { it.first == codes[1] && it.second > 0 && it.third in 0.01f..0.99f })
            page.selectSemester(codes[0])
        }
        awaitSettled(0)
        main {
            assertTrue("较早学期从左侧轻移进入", movements.any { it.first == codes[0] && it.second < 0 && it.third in 0.01f..0.99f })
            movements.clear()
            page.refresh(recenter = false)
        }
        Thread.sleep(400L)
        main { assertTrue("同一学期刷新不重复播放学期动画", movements.isEmpty()) }
    }

    @Test fun rapidSelectionKeepsOnlyLatestSnapshotAndTouchOrLeavingThePageFinishesTheTransition() {
        main { page.selectSemester(codes[1]); page.selectSemester(codes[2]); page.refresh(recenter = false) }
        awaitSettled(2)
        main { page.selectSemester(codes[0]) }
        await { field(page, "semesterOverlay") != null }
        main {
            val now = android.os.SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL)) {
                MotionEvent.obtain(now, now, action, page.width / 2f, 1f, 0).also { page.dispatchTouchEvent(it); it.recycle() }
            }
            assertResting()
            page.selectSemester(codes[1])
        }
        await { field(page, "semesterOverlay") != null }
        main {
            show(BottomPillBar.Tab.SETTINGS)
            assertResting()
            show(BottomPillBar.Tab.TIMETABLE)
        }
        awaitSettled(1)
    }

    @Test fun disabledAnimationsApplyTheSelectedSemesterDirectly() {
        shell("settings put global animator_duration_scale 0")
        Thread.sleep(400L)
        main { page.selectSemester(codes[1]) }
        awaitSettled(1)
        main { assertTrue(movements.isEmpty()) }
    }

    private fun awaitSettled(index: Int) {
        await { field(page, "displayedSemester") == codes[index] && field(page, "semesterOverlay") == null }
        main {
            assertEquals(codes[index], AppCore.prefs.selectedSemester)
            assertEquals(index + 2, field(page, "viewedWeek"))
            assertEquals("过渡测试学期${index + 1} ▾", (field(page, "semesterChip") as TextView).text.toString())
            val grid = (field(page, "pager") as WeekPager).currentGrid
            @Suppress("UNCHECKED_CAST") val courses = field(grid, "courses") as List<Course>
            assertEquals(listOf("过渡测试课程${index + 1}"), courses.map { it.name })
            assertEquals(codes[index], field(grid, "courseColorScope"))
            assertResting()
        }
    }
    private fun assertResting() {
        assertNull(field(page, "semesterOverlay"))
        assertNull(field(page, "semesterAnimator"))
        assertEquals(1f, (field(page, "column") as View).alpha, 0f)
        assertEquals(0f, (field(page, "column") as View).translationX, 0f)
    }
    private fun show(tab: BottomPillBar.Tab) = MainActivity::class.java
        .getDeclaredMethod("show", BottomPillBar.Tab::class.java, LocalDate::class.java)
        .apply { isAccessible = true }.invoke(activity, tab, null)
    private fun dialogs(): List<Dialog> {
        @Suppress("UNCHECKED_CAST") val references = field(GlassDialog, "openDialogs") as List<WeakReference<Dialog>>
        return references.mapNotNull { it.get()?.takeIf(Dialog::isShowing) }
    }
    private fun text(view: View, value: String): TextView? {
        if (view is TextView && view.text.toString() == value) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) text(view.getChildAt(i), value)?.let { return it }
        return null
    }
    private fun field(instance: Any, name: String): Any? = instance.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(instance)
    private fun await(condition: () -> Boolean) {
        val until = android.os.SystemClock.uptimeMillis() + 5_000L
        while (android.os.SystemClock.uptimeMillis() < until) {
            var ready = false
            main { ready = condition() }
            if (ready) return
            Thread.sleep(20L)
        }
        fail("等待学期切换完成超时")
    }
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command)).bufferedReader().use { it.readText() }
}
