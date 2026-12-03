package cn.wyu.timetable.ui

import android.content.BroadcastReceiver
import android.content.Intent
import android.view.View
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.ui.timetable.TimetableGridView
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import cn.wyu.timetable.ui.timetable.TimetablePage
import cn.wyu.timetable.ui.timetable.WeekPager
import cn.wyu.timetable.ui.agenda.AgendaPage

@RunWith(AndroidJUnit4::class)
class CalendarRefreshTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val semester = "calendar-${UUID.randomUUID()}"
    private val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
    private val saved = mutableMapOf<String, String>()
    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var activity: MainActivity
    private lateinit var page: TimetablePage
    private val pager get() = field(page, "pager") as WeekPager
    private fun main(work: () -> Unit) = instrumentation.runOnMainSync(work)
    private fun field(target: Any, key: String): Any = target.javaClass.getDeclaredField(key)
        .apply { isAccessible = true }.get(target)!!
    private fun set(target: Any, key: String, value: Any) = target.javaClass.getDeclaredField(key)
        .apply { isAccessible = true }.set(target, value)
    private fun column(grid: TimetableGridView) = field(grid, "todayColumn") as Int
    private fun headers() = field(page, "weekdayHeaders") as Array<*>

    @Before fun setUp() {
        main {
            listOf("selectedSemester", "examCheckedDate", "scheduleCheckedDate").forEach { saved[it] = AppCore.prefs.getString(it) }
            AppCore.prefs.selectedSemester = semester
            AppCore.prefs.setLastWeek(semester, 2)
            listOf("examCheckedDate", "scheduleCheckedDate").forEach { AppCore.prefs.putString(it, today.toString()) }
        }
        val firstMonday = today.minusDays((today.dayOfWeek.value - 1).toLong()).minusWeeks(1)
        (1..3).forEach { week -> AppCore.courses.saveWeekDates(semester, week, (1..7).map { day ->
            day to firstMonday.plusWeeks((week - 1).toLong()).plusDays((day - 1).toLong()).toString()
        }) }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.onActivity { activity = it }
        await { (field(activity, "timetablePage") as? TimetablePage)?.let {
            page = it
            field(page, "currentTeachingWeek") == 2 && column(pager.currentGrid) == today.dayOfWeek.value
        } == true }
    }

    @After fun tearDown() {
        if (::scenario.isInitialized) scenario.close()
        AppCore.db.withTransaction { db ->
            db.delete("week_dates", "semester = ?", arrayOf(semester))
            db.delete("app_prefs", "key = ?", arrayOf("lastWeek:$semester"))
        }
        main { saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }; AgendaPage.discardPrewarm() }
    }

    private fun makeYesterdayStale() {
        set(activity, "calendarDate", today.minusDays(1))
        // 留存到次日的页面，其已应用快照也必须属于昨天，不能只改高亮。
        set(field(page, "appliedSnapshot"), "firstDate", today.minusDays(1))
        (field(page, "dateLine") as TextView).text = today.minusDays(1).let { "${it.year}/${it.monthValue}/${it.dayOfMonth}" }
        pager.currentGrid.setTodayHighlight(today.minusDays(1).dayOfWeek.value)
        (headers()[1] as TimetableGridView).setTodayHighlight(today.minusDays(1).dayOfWeek.value)
    }

    @Test fun resumingTheSameActivityRepairsYesterdayHighlightAndDateLine() {
        scenario.moveToState(Lifecycle.State.CREATED)
        main { makeYesterdayStale() }
        scenario.moveToState(Lifecycle.State.RESUMED)
        await { column(pager.currentGrid) == today.dayOfWeek.value &&
            column(headers()[1] as TimetableGridView) == today.dayOfWeek.value }
        main {
            assertSame(activity, page.context)
            assertEquals(2, field(page, "viewedWeek"))
            assertEquals("${today.year}/${today.monthValue}/${today.dayOfMonth}", (field(page, "dateLine") as TextView).text.toString())
            assertEquals(today, field(activity, "calendarDate"))
        }
    }

    @Test fun foregroundMinuteTickRepairsTheDateWithoutRecreatingThePage() {
        main {
            makeYesterdayStale()
            (field(activity, "calendarReceiver") as BroadcastReceiver).onReceive(activity, Intent(Intent.ACTION_TIME_TICK))
        }
        await { column(pager.currentGrid) == today.dayOfWeek.value }
        main { assertSame(page, field(activity, "timetablePage")); assertEquals(2, field(page, "viewedWeek")) }
    }

    @Test fun crossingAWeekBoundaryKeepsTheViewedWeekAndMovesHighlightToTheCorrectNeighbour() {
        main {
            TimetablePage::class.java.getDeclaredMethod("setViewed", Int::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
                .apply { isAccessible = true }.invoke(page, 1, true, false)
        }
        await { field(page, "displayedWeek") == 1 }
        main {
            set(page, "currentTeachingWeek", 1)
            makeYesterdayStale()
            pager.nextGrid.setTodayHighlight(0)
            (field(activity, "calendarReceiver") as BroadcastReceiver).onReceive(activity, Intent(Intent.ACTION_DATE_CHANGED))
        }
        await { field(page, "currentTeachingWeek") == 2 && column(pager.currentGrid) == 0 &&
            column(pager.nextGrid) == today.dayOfWeek.value }
        main {
            assertEquals(1, field(page, "viewedWeek"))
            assertTrue((field(page, "weekLine") as TextView).text.contains("非本周"))
            assertEquals(0, column(headers()[1] as TimetableGridView))
            assertEquals(today.dayOfWeek.value, column(headers()[2] as TimetableGridView))
            assertEquals(View.VISIBLE, (field(page, "fabHolder") as View).visibility)
        }
    }

    @Test fun aNewActivityRejectsThePreviousDaysPrewarmedSnapshotAfterCrossingAWeek() {
        scenario.close()
        fun seed(firstMonday: LocalDate) = (1..3).forEach { week ->
            AppCore.courses.saveWeekDates(semester, week, (1..7).map { day ->
                day to firstMonday.plusWeeks((week - 1).toLong()).plusDays((day - 1).toLong()).toString()
            })
        }
        val monday = today.minusDays((today.dayOfWeek.value - 1).toLong())
        main { AppCore.prefs.setLastWeek(semester, 0) }
        seed(monday)
        TimetablePage.prewarm()
        val cached = TimetablePage::class.java.getDeclaredField("prewarmed").apply { isAccessible = true }
            .get(null) as java.util.concurrent.Future<*>
        val snapshot = cached.get(5, java.util.concurrent.TimeUnit.SECONDS)!!
        set(snapshot, "capturedDate", today.minusDays(1))
        seed(monday.minusWeeks(1))
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.onActivity { activity = it }
        await {
            page = field(activity, "timetablePage") as TimetablePage
            field(page, "displayedWeek") == 2 && column(pager.currentGrid) == today.dayOfWeek.value
        }
    }

    private fun await(condition: () -> Boolean) {
        repeat(150) {
            var ready = false
            main { ready = runCatching(condition).getOrDefault(false) }
            if (ready) return
            Thread.sleep(100)
        }
        main { assertTrue("日期刷新未完成", condition()) }
    }
}
