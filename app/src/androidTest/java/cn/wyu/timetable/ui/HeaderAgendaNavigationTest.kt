package cn.wyu.timetable.ui

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.TimetableGridView
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class HeaderAgendaNavigationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val semester = "header-agenda-${UUID.randomUUID()}"
    private val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
    private val monday = today.minusDays((today.dayOfWeek.value - 1).toLong())
    private val saved = mutableMapOf<String, String>()
    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var activity: MainActivity
    private lateinit var timetable: TimetablePage

    @Before fun setUp() {
        main {
            listOf("selectedSemester", "examCheckedDate", "scheduleCheckedDate", "animationDurationMillis").forEach {
                saved[it] = AppCore.prefs.getString(it)
            }
            AppCore.prefs.selectedSemester = semester
            AppCore.prefs.setLastWeek(semester, 1)
            listOf("examCheckedDate", "scheduleCheckedDate").forEach { AppCore.prefs.putString(it, today.toString()) }
            AppCore.courses.saveWeekDates(semester, 1, (1..7).map { it to monday.plusDays((it - 1).toLong()).toString() })
            AgendaPage.discardPrewarm()
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.onActivity { activity = it }
        main { rootTab(BottomPillBar.Tab.TIMETABLE); timetable = field(activity, "timetablePage") as TimetablePage }
        await { field(timetable, "viewedWeek") == 1 && settled(timetable) && activity.hasWindowFocus() &&
            (field(timetable, "weekdayHeaders") as Array<*>)[1].let { (it as View).width > 0 } }
    }

    @After fun tearDown() {
        if (::scenario.isInitialized) scenario.close()
        main {
            AppCore.db.writableDatabase.delete("week_dates", "semester = ?", arrayOf(semester))
            AppCore.db.writableDatabase.delete("app_prefs", "key = ?", arrayOf("lastWeek:$semester"))
            saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
            AgendaPage.discardPrewarm()
        }
    }

    @Test fun firstHeaderJumpShowsTheRequestedDateAndAgendaControls() {
        tapHeader(2)
        assertAgenda(2)
    }

    @Test fun cachedAgendaCanBeOpenedFromDifferentHeaderDatesAtEveryAnimationSpeed() {
        for ((index, duration) in listOf(100, 300, 500).withIndex()) {
            main { AppCore.prefs.animationDurationMillis = duration }
            tapHeader(index + 1)
            assertAgenda(index + 1)
            main { rootTab(BottomPillBar.Tab.TIMETABLE) }
            await { settled(timetable) }
        }
    }

    @Test fun headerJumpReplacesAnotherMoreTabAndSurvivesRepeatedDatePreparation() {
        main {
            rootTab(BottomPillBar.Tab.AGENDA)
            val more = field(activity, "morePage") as MorePage
            (field(more, "dock") as MoreTabDock).onTab!!(MoreTab.FITNESS)
        }
        await { (field(activity, "morePage") as MorePage).let { settled(it) && field(it, "selected") == MoreTab.FITNESS } }
        main { rootTab(BottomPillBar.Tab.TIMETABLE) }
        await { settled(timetable) }
        tapHeader(4)
        assertAgenda(4)
        main {
            val more = field(activity, "morePage") as MorePage
            more.openAgenda(monday.plusDays(4))
            more.openAgenda(monday.plusDays(5))
        }
        assertAgenda(6)
    }

    private fun tapHeader(day: Int) {
        await { settled(timetable) && activity.hasWindowFocus() }
        var x = 0f; var y = 0f
        main {
            val header = (field(timetable, "weekdayHeaders") as Array<*>)[1] as TimetableGridView
            val bounds = requireNotNull(header.headerDayBounds(day))
            val location = IntArray(2).also(header::getLocationOnScreen)
            x = location[0] + bounds.centerX(); y = location[1] + bounds.centerY()
        }
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            instrumentation.sendPointerSync(event); event.recycle()
        }
    }

    private fun assertAgenda(day: Int) {
        await {
            val more = field(activity, "morePage") as? MorePage ?: return@await false
            val agenda = more.agenda
            settled(more) && settled(agenda) && field(more, "selected") == MoreTab.AGENDA &&
                agenda.selectedDate() == monday.plusDays((day - 1).toLong()) &&
                (field(agenda, "content") as View).alpha == 1f
        }
        main {
            val agenda = (field(activity, "morePage") as MorePage).agenda
            val date = monday.plusDays((day - 1).toLong())
            val title = field(agenda, "dateTitle") as TextView
            assertEquals("${date.year}/${date.monthValue}/${date.dayOfMonth}", title.text.toString())
            assertTrue("日期栏应实际显示", title.getGlobalVisibleRect(android.graphics.Rect()))
            assertTrue("新增日程入口应实际显示", (field(agenda, "addHolder") as View).getGlobalVisibleRect(android.graphics.Rect()))
            assertEquals(true, field(agenda, "running"))
        }
    }

    private fun rootTab(tab: BottomPillBar.Tab) = (field(activity, "pill") as BottomPillBar).onTab!!(tab)
    private fun settled(view: View) = view.isShown && view.width > 0 && view.alpha == 1f && view.clipBounds == null
    private fun field(value: Any, name: String): Any? = value.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(value)
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun await(check: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 8_000
        while (SystemClock.uptimeMillis() < end) {
            var done = false; main { done = check() }; if (done) return; Thread.sleep(25)
        }
        fail("课表表头跳转后未完整显示日程")
    }
}
