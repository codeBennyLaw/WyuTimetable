package cn.wyu.timetable.ui

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.R
import cn.wyu.timetable.ui.timetable.TimetableGridView
import cn.wyu.timetable.data.Exam
import cn.wyu.timetable.data.ManualAgenda
import cn.wyu.timetable.data.SemesterInfo
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import cn.wyu.timetable.ui.timetable.TimetablePage
import cn.wyu.timetable.ui.timetable.WeekPager

/** 读取真实快照并检查实际绘制像素，覆盖主题插值、分页和编辑后的刷新。 */
@RunWith(AndroidJUnit4::class)
class AgendaHeaderMarkersTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val saved = mutableMapOf<String, String>()
    private val semesters = listOf("999601", "999602")
    private val ownedSemesters = mutableListOf<String>()
    private val taskIds = mutableListOf<Long>()
    private val monday = LocalDate.of(2096, 10, 15).with(java.time.DayOfWeek.MONDAY)
    private var activity: MainActivity? = null

    @Before fun setUp() = main {
        listOf("selectedSemester", "agendaTags", "agendaTagColors", "examCheckedDate", "scheduleCheckedDate",
            "reminderEnabled", "examReminderEnabled", "lastWeek:${semesters[0]}", "lastWeek:${semesters[1]}")
            .forEach { saved[it] = AppCore.prefs.getString(it) }
        val today = LocalDate.now(ZoneId.of("Asia/Shanghai")).toString()
        AppCore.prefs.putString("examCheckedDate", today)
        AppCore.prefs.putString("scheduleCheckedDate", today)
        AppCore.prefs.reminderEnabled = false
        AppCore.prefs.examReminderEnabled = false
    }

    @After fun tearDown() = main {
        activity?.finish()
        taskIds.forEach { AppCore.agendaTasks.delete(it) }
        ownedSemesters.forEach { code ->
            AppCore.exams.replace(code, emptyList())
            AppCore.db.writableDatabase.delete("week_dates", "semester = ?", arrayOf(code))
        }
        AppCore.courses.deleteSemesters(ownedSemesters)
        saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
    }

    @Test fun markerColorsMatchBadgesInBothThemesAndDuringTransition() = main {
        for (night in listOf(false, true)) {
            val configuration = Configuration(context.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                    if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            }
            val themed = context.createConfigurationContext(configuration)
            val labels = mapOf(monday.toString() to listOf("考试", "日程", "表头测试标签"))
            val badges = AgendaBadge.colors(themed, labels.values.single())
            val grid = TimetableGridView(themed).apply {
                headerOnly = true
                setWeekDates(mapOf(1 to monday.toString()))
                setAgendaMarkers(AgendaBadge.markers(themed, labels))
            }
            val theme = ThemePalette(themed)
            for (fraction in listOf(0f, 0.5f, 1f)) {
                grid.retheme { theme.color(it, fraction, false, night) }
                val expected = labels.values.single().map { label ->
                    AgendaBadge.resource(label)?.let { theme.color(it, fraction, false, night) } ?: badges.getValue(label)
                }
                val bitmap = render(grid)
                try { assertEquals(expected, markerRuns(grid, bitmap, 1)) } finally { bitmap.recycle() }
            }
            grid.reloadColors()
            val bitmap = render(grid)
            try {
                assertEquals(badges.values.toList(), markerRuns(grid, bitmap, 1))
                java.io.File(context.filesDir, "issue-36-header-${if (night) "dark" else "light"}.png")
                    .outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally { bitmap.recycle() }
        }
    }

    @Test fun duplicateColorsMergeAndDenseMarkersStayInTheirDayAtLargeTextSizes() = main {
        val configuration = Configuration(context.resources.configuration).apply { fontScale = 2f }
        val grid = TimetableGridView(context.createConfigurationContext(configuration)).apply {
            headerOnly = true
            setWeekDates(mapOf(1 to monday.toString(), 2 to monday.plusDays(1).toString()))
            val color = context.getColor(R.color.countdown_next)
            setAgendaMarkers(mapOf(monday.toString() to List(4) { AgendaBadge.Tone(null, color) }))
        }
        val first = render(grid, 375)
        try {
            assertEquals(listOf(context.getColor(R.color.countdown_next)), markerRuns(grid, first, 1))
            assertTrue(markerRuns(grid, first, 2).isEmpty())
        } finally { first.recycle() }
        val tones = (0..9).map { AgendaBadge.Tone(null, android.graphics.Color.rgb(30 + it * 20, 80, 160)) }
        grid.setAgendaMarkers(mapOf(monday.toString() to tones))
        for (width in listOf(375, 840)) {
            val image = render(grid, width)
            try {
                assertEquals(tones.map { it.color }, markerRuns(grid, image, 1))
                assertTrue(markerRuns(grid, image, 2).isEmpty())
            } finally { image.recycle() }
        }
        grid.setAgendaMarkers(emptyMap())
        val empty = render(grid)
        try { assertTrue(markerRuns(grid, empty, 1).isEmpty()) } finally { empty.recycle() }
    }

    @Test fun snapshotsIncludeManualEventsAndScopeExamsToTheSelectedSemester() {
        var taskId = 0L
        main {
            semesters.forEach { code ->
                assertNull("测试学期不能覆盖已有数据", AppCore.courses.semesterLabel(code))
                AppCore.courses.upsertSemester(SemesterInfo(code, "表头测试$code", true, 0, 1))
                ownedSemesters += code
                for (week in 1..3) AppCore.courses.saveWeekDates(code, week, (1..7).map {
                    it to monday.plusWeeks((week - 2).toLong()).plusDays((it - 1).toLong()).toString()
                })
                AppCore.prefs.setLastWeek(code, 2)
            }
            AppCore.exams.replace(semesters[0], listOf(Exam("header-test-1", semesters[0], "考试1", "期末",
                monday.toString(), "09:00", "10:00")))
            AppCore.exams.replace(semesters[1], listOf(Exam("header-test-2", semesters[1], "考试2", "期末",
                monday.plusDays(1).toString(), "09:00", "10:00")))
            taskId = save(ManualAgenda(title = "标签测试", date = monday.plusDays(2).toString(),
                startTime = "10:00", endTime = "11:00", tags = listOf("线上", "日程")))
            save(ManualAgenda(title = "无标签", date = monday.plusDays(3).toString(),
                startTime = "10:00", endTime = "11:00", tags = emptyList()))
            save(ManualAgenda(title = "下周", date = monday.plusWeeks(1).toString(),
                startTime = "10:00", endTime = "11:00", tags = listOf("实验")))
            AppCore.prefs.selectedSemester = semesters[0]
        }
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        lateinit var page: TimetablePage
        main { page = field(activity!!, "timetablePage") as TimetablePage }
        await { field(page, "displayedSemester") == semesters[0] }
        main {
            val headers = headers(page)
            assertHeader(headers[1], 1, "考试")
            assertHeader(headers[1], 2, null)
            assertHeader(headers[1], 3, "日程")
            assertHeader(headers[1], 4, null)
            assertHeader(headers[2], 1, "实验")
            AppCore.agendaTasks.save(AppCore.agendaTasks.find(taskId)!!.copy(tags = listOf("线上")))
            page.refresh(recenter = false)
        }
        await { colors(headers(page)[1], 3) == listOf(activity!!.getColor(R.color.course_2)) }
        main { AppCore.agendaTasks.delete(taskId); page.refresh(recenter = false) }
        await { colors(headers(page)[1], 3).isEmpty() }
        main { (field(page, "pager") as WeekPager).animateJump(1) {} }
        await { field(page, "displayedWeek") == 3 }
        main {
            assertHeader(headers(page)[1], 1, "实验")
            (field(page, "pager") as WeekPager).animateJump(-1) {}
        }
        await { field(page, "displayedWeek") == 2 }
        main { assertHeader(headers(page)[1], 1, "考试") }
        main { page.selectSemester(semesters[1]) }
        await { field(page, "displayedSemester") == semesters[1] && field(page, "switchOverlay") == null }
        main {
            assertHeader(headers(page)[1], 1, null)
            assertHeader(headers(page)[1], 2, "考试")
            assertHeader(headers(page)[2], 1, "实验")
        }
    }

    private fun save(task: ManualAgenda): Long = AppCore.agendaTasks.save(task).also { taskIds += it }
    private fun assertHeader(grid: TimetableGridView, day: Int, label: String?) {
        val expected = label?.let { listOf(AgendaBadge.colors(grid.context, listOf(it)).getValue(it)) }.orEmpty()
        assertEquals(expected, colors(grid, day))
    }
    private fun colors(grid: TimetableGridView, day: Int): List<Int> {
        val image = render(grid)
        return try { markerRuns(grid, image, day) } finally { image.recycle() }
    }
    private fun render(grid: TimetableGridView, widthDp: Int = 420): Bitmap {
        grid.measure(View.MeasureSpec.makeMeasureSpec(Glass.dp(grid.context, widthDp), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        grid.layout(0, 0, grid.measuredWidth, grid.measuredHeight)
        return Bitmap.createBitmap(grid.width, grid.height, Bitmap.Config.ARGB_8888).also {
            val canvas = Canvas(it)
            canvas.drawColor(grid.context.getColor(R.color.app_bg))
            grid.draw(canvas)
        }
    }
    private fun markerRuns(grid: TimetableGridView, image: Bitmap, day: Int): List<Int> {
        val labelWidth = field(grid, "labelWidth") as Float
        val dayWidth = field(grid, "dayWidth") as Float
        val inset = Glass.dp(grid.context, 2)
        val start = (labelWidth + (day - 1) * dayWidth).toInt() + inset
        val end = (labelWidth + day * dayWidth).toInt() - inset
        val y = image.height - Glass.dp(grid.context, 3)
        val background = grid.context.getColor(R.color.app_bg)
        val colors = mutableListOf<Int>()
        var runStart = -1
        for (x in start..end) {
            if (x < end && image.getPixel(x, y) != background) {
                if (runStart < 0) runStart = x
            } else if (runStart >= 0) {
                colors += image.getPixel((runStart + x - 1) / 2, y)
                runStart = -1
            }
        }
        return colors
    }
    @Suppress("UNCHECKED_CAST")
    private fun headers(page: TimetablePage) = field(page, "weekdayHeaders") as Array<TimetableGridView>
    private fun field(instance: Any, name: String): Any? = instance.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(instance)
    private fun await(condition: () -> Boolean) {
        val until = android.os.SystemClock.uptimeMillis() + 6_000
        while (android.os.SystemClock.uptimeMillis() < until) {
            var ready = false
            main { ready = condition() }
            if (ready) return
            Thread.sleep(25)
        }
        fail("等待表头数据刷新超时")
    }
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
}
