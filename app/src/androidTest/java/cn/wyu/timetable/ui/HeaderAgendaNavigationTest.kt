package cn.wyu.timetable.ui

import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.ui.timetable.TimetableGridView
import cn.wyu.timetable.Course
import cn.wyu.timetable.data.ManualAgenda
import cn.wyu.timetable.data.StoredCourse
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
            AppCore.db.writableDatabase.delete("courses", "semester = ?", arrayOf(semester))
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

    @Test fun accessibilityExposesTheCurrentWeekDatesAndOpensTheSelectedAgenda() {
        await { (field(timetable, "headerDates") as Array<*>)[1].let { (it as Map<*, *>).size == 7 } }
        main {
            val headers = (field(timetable, "weekdayHeaders") as Array<*>).filterIsInstance<TimetableGridView>()
            val provider = requireNotNull(headers[1].accessibilityNodeProvider)
            assertEquals(7, provider.createAccessibilityNodeInfo(AccessibilityNodeProvider.HOST_VIEW_ID)!!.childCount)
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, headers[0].importantForAccessibility)
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, headers[2].importantForAccessibility)
            val tuesday = provider.createAccessibilityNodeInfo(2)!!
            val date = monday.plusDays(1)
            assertEquals("星期二，${date.year}年${date.monthValue}月${date.dayOfMonth}日", tuesday.contentDescription)
            assertTrue(tuesday.isHeading)
            assertTrue(tuesday.actionList.any { it.label == "调换课表" })
            assertTrue(provider.performAction(2, AccessibilityNodeInfo.ACTION_CLICK, null))
        }
        assertAgenda(2)
    }

    @Test fun accessibilityCourseCardAnnouncesTimeAndUsesTheActualCardActions() {
        main {
            val course = Course(dayOfWeek = 1, periodStart = 1, periodEnd = 2, name = "无障碍测试课程",
                teacher = "测试老师", location = "教学楼101", startTime = "08:15", endTime = "09:50",
                conflictGroup = "test-conflict", conflictCount = 2)
            val grid = TimetableGridView(activity).apply {
                showWeekHeader = false
                setWeekDates(mapOf(1 to monday.toString()))
                setCourses(listOf(course))
                measure(View.MeasureSpec.makeMeasureSpec(960, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1500, View.MeasureSpec.EXACTLY))
                layout(0, 0, 960, 1500)
            }
            val provider = requireNotNull(grid.accessibilityNodeProvider)
            assertEquals(1, provider.createAccessibilityNodeInfo(AccessibilityNodeProvider.HOST_VIEW_ID)!!.childCount)
            val card = provider.createAccessibilityNodeInfo(8)!!
            assertTrue(card.contentDescription.contains("无障碍测试课程"))
            assertTrue(card.contentDescription.contains("08:15 至 09:50"))
            assertTrue(card.contentDescription.contains("教学楼101"))
            val actions = mutableListOf<String>()
            grid.onCourseClick = { actions += it.name }
            grid.onConflictClick = { actions += it.conflictGroup }
            assertTrue(provider.performAction(8, AccessibilityNodeInfo.ACTION_CLICK, null))
            val conflict = card.actionList.single { it.label == "切换冲突课程" }
            assertTrue(provider.performAction(8, conflict.id, null))
            assertEquals(listOf(course.name, course.conflictGroup), actions)
        }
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

    @Test fun timetableAppliesFieldAndPeriodChangesWithSystemAnimationsDisabled() {
        fun shell(command: String): String = android.os.ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand(command)).bufferedReader().use { it.readText().trim() }
        val scale = shell("settings get global animator_duration_scale")
        try {
            shell("settings put global animator_duration_scale 0")
            await { !android.animation.ValueAnimator.areAnimatorsEnabled() }
            main {
                val grid = (field(timetable, "pager") as WeekPager).currentGrid
                val sample = Course(1, 1, 2, "课表动效测试", teacher = "原教师", location = "原教室", sourceId = 42)
                grid.setCourses(listOf(sample))
                grid.setCourses(listOf(sample.copy(teacher = "新教师", location = "新教室", periodEnd = 3)),
                    animateUpdate = true)
                val rows = (field(grid, "courses") as List<*>).filterIsInstance<Course>()
                assertEquals(3, rows.single().periodEnd)
                assertEquals("新教室", rows.single().location)
                assertFalse(grid.isUpdatingDetails)
            }
        } finally {
            shell(if (scale == "null") "settings delete global animator_duration_scale" else "settings put global animator_duration_scale $scale")
        }
    }

    @Test fun timetableBindsNewCoursesBeforeReturningAndOnlyAnimatesVisibleRefreshes() {
        val column = field(timetable, "column") as View
        fun moving() = (field(timetable, "pager") as WeekPager).currentGrid.isUpdatingDetails
        val course = StoredCourse(semester = semester, week = 1, dayOfWeek = today.dayOfWeek.value,
            periodStart = 1, periodEnd = 2, periods = setOf(1, 2), name = "课表同步样例",
            date = today.toString(), startTime = "08:15", endTime = "09:50", location = "初始教室")
        var courseId = 0L
        fun appliedRoom(): String? {
            val snapshot = field(timetable, "appliedSnapshot") ?: return null
            return (field(snapshot, "current") as List<*>).filterIsInstance<Course>()
                .firstOrNull { it.sourceId == courseId }?.location
        }
        main {
            courseId = AppCore.courses.insert(course)
            AppCore.syncEngine.afterDataChange?.invoke(cn.wyu.timetable.sync.AcademicDataChange(timetableSemesters = setOf(semester)))
        }
        await { appliedRoom() == "初始教室" && column.alpha == 1f }
        main {
            AppCore.courses.update(requireNotNull(AppCore.courses.find(courseId)).copy(location = "前台教室"))
            AppCore.syncEngine.afterDataChange?.invoke(cn.wyu.timetable.sync.AcademicDataChange(timetableSemesters = setOf(semester)))
        }
        await { appliedRoom() == "前台教室" && moving() && column.alpha == 1f }
        main {
            rootTab(BottomPillBar.Tab.SETTINGS)
            assertFalse(moving())
        }
        await { !timetable.isShown }
        main {
            AppCore.courses.update(requireNotNull(AppCore.courses.find(courseId)).copy(location = "后台教室"))
            AppCore.syncEngine.afterDataChange?.invoke(cn.wyu.timetable.sync.AcademicDataChange(timetableSemesters = setOf(semester)))
        }
        await { appliedRoom() == "后台教室" }
        main {
            assertFalse(moving())
            rootTab(BottomPillBar.Tab.TIMETABLE)
            assertEquals("切回当下已绑定新教室", "后台教室", appliedRoom())
            assertEquals(1f, column.alpha, 0f)
        }
        await { settled(timetable) }
        main { assertFalse(moving()) }
    }

    @Test fun timetableSkipsUpdatesFromOtherSemestersAndRecords() {
        main {
            val generation = field(timetable, "refreshGeneration") as java.util.concurrent.atomic.AtomicLong
            val before = generation.get()
            val callback = checkNotNull(AppCore.syncEngine.afterDataChange)
            callback(cn.wyu.timetable.sync.AcademicDataChange(timetableSemesters = setOf("200001")))
            callback(cn.wyu.timetable.sync.AcademicDataChange(recordKinds = setOf("GRADES", "CREDITS", "FITNESS")))
            assertEquals(before, generation.get())
            callback(cn.wyu.timetable.sync.AcademicDataChange(examSemesters = setOf(semester)))
            assertEquals(before + 1, generation.get())
        }
    }

    @Test fun refreshedAgendaRowsMoveOnlyWhileAgendaIsSelected() {
        main { rootTab(BottomPillBar.Tab.AGENDA) }
        val more = field(activity, "morePage") as MorePage
        val agenda = more.agenda
        val pane = requireNotNull((field(agenda, "panes") as Array<*>)[1])
        val motion = requireNotNull(field(pane, "motion"))
        val list = field(pane, "list") as ViewGroup
        fun containsTitle(view: View, title: String): Boolean = when (view) {
            is TextView -> view.text.toString() == title
            is ViewGroup -> (0 until view.childCount).any { containsTitle(view.getChildAt(it), title) }
            else -> false
        }
        var id = 0L
        fun publish(title: String) = main {
            id = AppCore.agendaTasks.save(ManualAgenda(id = id, title = title, date = today.toString(),
                startTime = "08:15", endTime = "09:50", tags = listOf("考试")))
            agenda.refresh()
            agenda.onDataChanged?.invoke(setOf(today.toString()), true)
        }
        try {
            await { settled(more) && settled(agenda) && field(agenda, "initialDataReady") == true }
            publish("日程前台样例")
            await { containsTitle(list, "日程前台样例") && field(motion, "animator") != null }
            main {
                (field(more, "dock") as MoreTabDock).onTab!!(MoreTab.FITNESS)
                assertNull(field(motion, "animator"))
            }
            await { !agenda.isShown }
            publish("日程后台样例")
            await { containsTitle(list, "日程后台样例") }
            main {
                assertNull(field(motion, "animator"))
                (field(more, "dock") as MoreTabDock).onTab!!(MoreTab.AGENDA)
                assertTrue(containsTitle(list, "日程后台样例"))
            }
            await { settled(agenda) }
            main { assertNull(field(motion, "animator")) }
        } finally { main { if (id != 0L) AppCore.agendaTasks.delete(id) } }
    }

    @Test fun agendaKeepsItsCacheOnReturnAndAppliesOnlyEditedDates() {
        main { rootTab(BottomPillBar.Tab.AGENDA) }
        val more = field(activity, "morePage") as MorePage
        val agenda = more.agenda
        val from = today.toString()
        val to = today.plusDays(1).toString()
        val other = today.plusDays(2).toString()
        val tasks = AppCore.agendaTasks
        val moved = ManualAgenda(title = "改期样例", date = from, startTime = "09:00", endTime = "10:00")
        val untouched = moved.copy(title = "其他日期缓存", date = other)
        var movedId = 0L
        var otherId = 0L
        fun titles(date: String): List<String> {
            val buckets = field(agenda, "eventsByDate") as Map<*, *>
            return (buckets[date] as? List<*>).orEmpty().filterIsInstance<cn.wyu.timetable.data.AgendaEvent>().map { it.title }
        }
        try {
            main {
                movedId = tasks.save(moved)
                otherId = tasks.save(untouched)
                agenda.refresh()
            }
            await { moved.title in titles(from) && untouched.title in titles(other) }
            main {
                tasks.save(moved.copy(id = movedId, date = to))
                tasks.save(untouched.copy(id = otherId, title = "未通知的其他日期改动"))
                agenda.refresh(setOf(from, to))
            }
            await { moved.title !in titles(from) && moved.title in titles(to) }
            val generation = field(agenda, "generation") as java.util.concurrent.atomic.AtomicLong
            val before = generation.get()
            main { rootTab(BottomPillBar.Tab.SETTINGS) }
            await { !agenda.isShown }
            main { rootTab(BottomPillBar.Tab.AGENDA) }
            await { settled(agenda) }
            main {
                assertEquals("切回日程沿用缓存", before, generation.get())
                assertTrue(untouched.title in titles(other))
                tasks.delete(movedId)
                agenda.refresh(setOf(to))
            }
            await { moved.title !in titles(to) && untouched.title in titles(other) }
        } finally {
            main {
                if (movedId != 0L) tasks.delete(movedId)
                if (otherId != 0L) tasks.delete(otherId)
            }
        }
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
