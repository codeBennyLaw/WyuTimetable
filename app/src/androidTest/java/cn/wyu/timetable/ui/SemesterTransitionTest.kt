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
import cn.wyu.timetable.ui.timetable.TimetablePage
import cn.wyu.timetable.ui.academic.DataValueText
import cn.wyu.timetable.ui.timetable.WeekPager
import cn.wyu.timetable.ui.dialog.GlassDialog

/** 通过真实学期、周次列表切换，检查不同过渡、周次恢复及并发刷新的最终数据。 */
@RunWith(AndroidJUnit4::class)
class SemesterTransitionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private lateinit var activity: MainActivity
    private lateinit var page: TimetablePage
    private val codes = listOf("999801", "999802", "999901")
    private val saved = mutableMapOf<String, String>()
    private lateinit var animationScale: String
    private data class Frame(val semester: String, val week: Int, val x: Float,
        val scale: Float, val oldScale: Float, val oldAlpha: Float)
    private val movements = mutableListOf<Frame>()
    private val observer = ViewTreeObserver.OnPreDrawListener {
        val overlay = field(page, "switchOverlay") as? View
        if (overlay != null) {
            val column = field(page, "column") as View
            movements += Frame(field(page, "displayedSemester") as String,
                field(page, "displayedWeek") as Int, column.translationX, column.scaleX, overlay.scaleX, overlay.alpha)
        }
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
            page.onSemesterSelected = { page.refresh(recenter = false) }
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

    @Test fun semesterPickerZoomsInPlaceAndKeepsEachSemestersSavedWeek() {
        main { (field(page, "semesterChip") as View).performClick() }
        await { dialogs().lastOrNull()?.window?.decorView?.let { text(it, "过渡测试学期2") } != null }
        main { text(dialogs().last().window!!.decorView, "过渡测试学期2")!!.performClick() }
        await {
            val chip = field(page, "semesterChip") as DataValueText
            chip.text.toString() == "过渡测试学期2 ▾" && chip.isTransitioning
        }
        awaitSettled(1)
        main {
            assertTrue("学期在原位置缩放交替", movements.any { it.semester == codes[1] &&
                it.scale < 1f && it.oldScale > 1f && it.oldAlpha in 0.01f..0.99f })
            page.selectSemester(codes[0])
        }
        awaitSettled(0)
        main {
            assertTrue(movements.any { it.semester == codes[0] && it.scale < 1f && it.oldScale > 1f })
            assertTrue("学期切换不横移", movements.all { it.x == 0f })
            movements.clear()
            page.refresh(recenter = false)
        }
        Thread.sleep(400L)
        main { assertTrue("同一学期刷新不重复播放学期动画", movements.isEmpty()) }
    }

    @Test fun topLeftWeekPickerUsesDirectionalSlideWithoutZooming() {
        chooseWeek(4)
        awaitWeek(4)
        main {
            assertTrue("之后的周从右侧进入", movements.any {
                it.week == 4 && it.x > 0f && it.oldAlpha in 0.01f..0.99f
            })
            assertTrue("周次过渡保持原大小", movements.all { it.scale == 1f && it.oldScale == 1f })
        }
        chooseWeek(2)
        awaitWeek(2)
        main {
            assertTrue("之前的周从左侧进入", movements.any { it.week == 2 && it.x < 0f })
            assertEquals(2, AppCore.prefs.lastWeek(codes[0]))
        }
    }

    @Test fun semesterWithoutAStoredPositionStartsOnItsCurrentTeachingWeek() {
        val monday = LocalDate.now(ZoneId.of("Asia/Shanghai")).with(
            java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY))
        main {
            AppCore.prefs.setLastWeek(codes[1], 0)
            AppCore.courses.saveWeekDates(codes[1], 8,
                (1..7).map { it to monday.plusDays((it - 1).toLong()).toString() })
            page.selectSemester(codes[1])
        }
        awaitWeek(8)
        main {
            assertEquals(codes[1], field(page, "displayedSemester"))
            assertEquals(8, field(page, "currentTeachingWeek"))
        }
    }

    @Test fun selectingAnotherWeekBeforeDataReturnsKeepsTheLatestChoice() {
        main {
            val select = TimetablePage::class.java.getDeclaredMethod("setViewed", Int::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType).apply { isAccessible = true }
            select.invoke(page, 7, true, true)
            select.invoke(page, 4, true, true)
            page.refresh(recenter = false)
        }
        awaitWeek(4)
        main {
            assertEquals(4, AppCore.prefs.lastWeek(codes[0]))
            assertEquals(codes[0], field(page, "displayedSemester"))
        }
    }

    @Test fun rapidSelectionKeepsOnlyLatestSnapshotAndTouchOrLeavingThePageFinishesTheTransition() {
        main { page.selectSemester(codes[1]); page.selectSemester(codes[2]); page.refresh(recenter = false) }
        awaitSettled(2)
        main { page.selectSemester(codes[0]) }
        await { field(page, "switchOverlay") != null }
        main {
            val now = android.os.SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL)) {
                MotionEvent.obtain(now, now, action, page.width / 2f, 1f, 0).also { page.dispatchTouchEvent(it); it.recycle() }
            }
            assertResting()
            page.selectSemester(codes[1])
        }
        await { field(page, "switchOverlay") != null }
        main {
            show(BottomPillBar.Tab.SETTINGS)
            assertResting()
            show(BottomPillBar.Tab.TIMETABLE)
        }
        awaitSettled(1)
    }

    @Test fun outgoingSnapshotKeepsTheOldCourseCardsAfterTheNewSemesterIsBound() {
        lateinit var expected: android.graphics.Bitmap
        main {
            page.javaClass.getDeclaredMethod("finishContentTransition").apply { isAccessible = true }.invoke(page)
            val column = field(page, "column") as View
            expected = android.graphics.Bitmap.createBitmap(column.width, column.height, android.graphics.Bitmap.Config.ARGB_8888)
            android.graphics.Canvas(expected).apply {
                drawColor(activity.getColor(cn.wyu.timetable.R.color.app_bg))
                column.draw(this)
            }
            page.selectSemester(codes[1])
        }
        try {
            await { field(page, "displayedSemester") == codes[1] && (field(page, "switchOverlay") as? View)?.isLaidOut == true }
            main {
                val overlay = requireNotNull(field(page, "switchOverlay")) as View
                val old = android.graphics.Bitmap.createBitmap(expected.width, expected.height, android.graphics.Bitmap.Config.ARGB_8888)
                try {
                    overlay.draw(android.graphics.Canvas(old))
                    assertTrue("旧课表的表头和课程卡应保持原来的绘制内容", old.sameAs(expected))
                } finally {
                    old.recycle()
                }
            }
        } finally {
            expected.recycle()
        }
    }

    @Test fun disabledAnimationsApplyTheSelectedSemesterDirectly() {
        shell("settings put global animator_duration_scale 0")
        Thread.sleep(400L)
        main { page.selectSemester(codes[1]) }
        awaitSettled(1)
        main { assertTrue(movements.isEmpty()) }
        chooseWeek(5)
        awaitWeek(5)
        main { assertTrue(movements.isEmpty()) }
    }

    @Test fun returningToCurrentWeekNeverFlashesTheWeeksFirstDate() {
        val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
        val monday = today.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY))
        main {
            for (week in 2..3) AppCore.courses.saveWeekDates(codes[0], week,
                (1..7).map { it to monday.plusWeeks((week - 2).toLong()).plusDays((it - 1).toLong()).toString() })
            page.refresh()
        }
        await { field(page, "currentTeachingWeek") == 2 }
        chooseWeek(3); awaitWeek(3)
        var beforeJumpGeneration = -1L
        val changes = mutableListOf<String>()
        val watcher = object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { changes += s.toString() }
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        }
        main {
            beforeJumpGeneration = (field(page, "refreshGeneration") as java.util.concurrent.atomic.AtomicLong).get()
            (field(page, "dateLine") as TextView).addTextChangedListener(watcher)
            (field(page, "fab") as View).performClick()
        }
        try {
            awaitWeek(2)
            main {
                val expected = "${today.year}/${today.monthValue}/${today.dayOfMonth}"
                assertTrue("日期确实完成切换", changes.isNotEmpty())
                assertTrue("切回本周的每次日期更新都直接使用当天：$changes", changes.all { it == expected })
                assertEquals("动画结束后沿用目标周快照", beforeJumpGeneration,
                    (field(page, "refreshGeneration") as java.util.concurrent.atomic.AtomicLong).get())
            }
        } finally { main { (field(page, "dateLine") as TextView).removeTextChangedListener(watcher) } }
    }

    private fun awaitSettled(index: Int) {
        await { field(page, "displayedSemester") == codes[index] && field(page, "switchOverlay") == null }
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
        assertNull(field(page, "switchOverlay"))
        assertNull(field(page, "switchAnimator"))
        assertEquals(1f, (field(page, "column") as View).alpha, 0f)
        assertEquals(0f, (field(page, "column") as View).translationX, 0f)
        assertEquals(1f, (field(page, "column") as View).scaleX, 0f)
        assertEquals(1f, (field(page, "column") as View).scaleY, 0f)
    }
    private fun chooseWeek(week: Int) {
        main { ((field(page, "weekLine") as View).parent as View).performClick() }
        await { dialogs().lastOrNull()?.window?.decorView?.let { text(it, "第 $week 周") } != null }
        main { text(dialogs().last().window!!.decorView, "第 $week 周")!!.performClick() }
    }
    private fun awaitWeek(week: Int) {
        await { field(page, "displayedWeek") == week && field(page, "switchOverlay") == null }
        main {
            assertEquals(week, field(page, "viewedWeek"))
            assertTrue((field(page, "weekLine") as TextView).text.startsWith("第 $week 周"))
            assertResting()
        }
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
