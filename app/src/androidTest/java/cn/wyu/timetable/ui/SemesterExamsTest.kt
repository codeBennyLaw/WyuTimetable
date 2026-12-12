package cn.wyu.timetable.ui

import android.app.Dialog
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.ListView
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.data.Exam
import cn.wyu.timetable.data.ManualAgenda
import cn.wyu.timetable.net.SemesterDiscovery
import cn.wyu.timetable.net.WeekMath
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import cn.wyu.timetable.ui.agenda.AgendaPage
import cn.wyu.timetable.ui.academic.AcademicRecordPage
import cn.wyu.timetable.ui.dialog.GlassDialog

/** 考试迁入更多子页面后的跨学期筛选、手动考试及日期跳转。 */
@RunWith(AndroidJUnit4::class)
class SemesterExamsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
    private val current = WeekMath.defaultSemesterCode(today)
    private val older = "200001"
    private lateinit var activity: MainActivity
    private lateinit var more: MorePage
    private lateinit var agenda: AgendaPage
    private val saved = mutableMapOf<String, String>()
    private val backup = mutableMapOf<String, List<Exam>>()
    private val ids = mutableListOf<Long>()

    @Before fun setUp() {
        main {
            listOf("examCheckedDate", "scheduleCheckedDate", "selectedSemester").forEach { saved[it] = AppCore.prefs.getString(it) }
            listOf("examCheckedDate", "scheduleCheckedDate").forEach { AppCore.prefs.putString(it, today.toString()) }
            listOf(current, older).forEach { backup[it] = AppCore.exams.forSemester(it) }
            AppCore.prefs.selectedSemester = older
            AppCore.exams.replace(current, listOf(Exam("more400-current", current, "本学期考试样例", "期末考试",
                today.plusDays(1).toString(), "09:01", "11:02", "北主楼401", "12")))
            AppCore.exams.replace(older, listOf(Exam("more400-old", older, "历史学期考试样例", "",
                today.minusDays(20).toString(), "09:00", "11:00")))
            AgendaPage.discardPrewarm()
        }
        activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        main {
            (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.AGENDA)
            more = field(activity, "morePage") as MorePage; agenda = more.agenda
        }
        await { settled(more) && field(agenda, "initialDataReady") == true }
    }

    @After fun tearDown() = main {
        GlassDialog.dismissAll(activity); activity.finish()
        ids.forEach(AppCore.agendaTasks::delete)
        backup.forEach { (semester, rows) -> AppCore.exams.replace(semester, rows) }
        saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
        AgendaPage.discardPrewarm()
    }

    @Test fun tabOpensTheFullPageAndFiltersCurrentAndHistoricalSemesters() {
        val future = "未来学期待考样例"
        val pending = listOf("本学期考试样例", future)
        val historical = "历史学期考试样例"
        main {
            ids += AppCore.agendaTasks.save(ManualAgenda(title = future, date = today.plusYears(1).toString(),
                startTime = "08:15", endTime = "09:00", tags = listOf("考试")))
            openExams()
        }
        val page = examPage()
        await { settled(page) && records(page) == pending }
        main {
            val filter = descendants(page).single { it.contentDescription?.startsWith("考试学期筛选") == true }
            assertTrue(filter.contentDescription.endsWith(SemesterDiscovery.synthesizeLabel(current)))
            assertTrue("考试现在是页面", dialogs().isEmpty())
        }
        chooseSemester(page, older)
        await { records(page) == pending + historical }
        main { descendants(page).single { it.contentDescription?.startsWith("排序：") == true }.performClick() }
        await { dialogs().isNotEmpty() }
        main {
            descendants(dialogs().last().window!!.decorView).filterIsInstance<TextView>()
                .single { it.text == "时间从晚到早" }.performClick()
        }
        await { dialogs().isEmpty() && field(requireNotNull(field(page, "rowMotion")), "running") == null }
        main {
            assertEquals(pending + historical, records(page))
            assertTrue((field(page, "summary") as TextView).text.startsWith("待考 2 场"))
        }
        chooseSemester(page, current)
        await { records(page) == pending }
        chooseSemester(page, "")
        await { records(page) == pending + historical }
    }

    @Test fun onlyTheGlassButtonOpensTheExamDayWhileCardTextStaysNonNavigating() {
        main { openExams() }
        val page = examPage()
        await { settled(page) }
        chooseSemester(page, current)
        await { texts(page).contains("本学期考试样例") && settled(page) }
        await { descendants(list(page)).any { it.contentDescription?.startsWith("查看日程：本学期考试样例") == true && it.width > 0 && !it.isLayoutRequested } }
        lateinit var card: View
        lateinit var button: View
        main {
            card = (0 until list(page).childCount).map { list(page).getChildAt(it) }.first { texts(it).contains("本学期考试样例") }
            button = descendants(card).single { it.contentDescription?.startsWith("查看日程：本学期考试样例") == true }
            assertTrue("跳转按钮只占卡片的一小部分", button.width < card.width / 2)
            assertEquals(Glass.dp(activity, 36), button.height)
            assertNull("整张卡片不再处理跳转", list(page).onItemClickListener)
        }
        val title = descendants(card).filterIsInstance<TextView>().single { it.text == "本学期考试样例" }
        tap(title)
        main { assertEquals("点击课程文字不会跳走", MoreTab.EXAMS, selected()) }
        tap(button)
        await { selected() == MoreTab.AGENDA && field(agenda, "day") == today.plusDays(1) && settled(agenda) }
        main { assertTrue(dialogs().isEmpty()) }
    }

    @Test fun scrollingFromTheGlassButtonDoesNotNavigateAndRecycledButtonsUseTheCurrentExamDate() {
        main {
            for (i in 2..12) ids += AppCore.agendaTasks.save(ManualAgenda(title = "滚动考试 $i", date = today.plusDays(i.toLong()).toString(),
                startTime = "09:00", endTime = "11:00", tags = listOf("考试")))
            AppCore.prefs.selectedSemester = current; openExams()
        }
        val page = examPage()
        lateinit var first: View
        await {
            if (!settled(page) || !activity.hasWindowFocus() || list(page).alpha != 1f || list(page).isLayoutRequested) false
            else descendants(list(page)).firstOrNull {
                val bounds = android.graphics.Rect()
                it.contentDescription?.startsWith("查看日程：") == true && it.width > 0 && !it.isLayoutRequested &&
                    it.getGlobalVisibleRect(bounds) && bounds.height() == it.height
            }?.also { first = it } != null
        }
        val pos = IntArray(2)
        var initialPosition = 0; var initialTop = 0
        main {
            first.getLocationOnScreen(pos)
            initialPosition = list(page).firstVisiblePosition; initialTop = list(page).getChildAt(0).top
        }
        val x = pos[0] + first.width / 2f
        val y = pos[1] + first.height / 2f
        val down = SystemClock.uptimeMillis()
        for (step in 0..10) {
            val event = android.view.MotionEvent.obtain(down, SystemClock.uptimeMillis(),
                if (step == 0) android.view.MotionEvent.ACTION_DOWN else if (step == 10) android.view.MotionEvent.ACTION_UP else android.view.MotionEvent.ACTION_MOVE,
                x, y - Glass.dp(activity, 180) * step / 10f, 0)
            instrumentation.sendPointerSync(event); event.recycle(); SystemClock.sleep(16)
        }
        await { list(page).firstVisiblePosition > initialPosition ||
            (list(page).firstVisiblePosition == initialPosition &&
                (list(page).getChildAt(0)?.top ?: initialTop) < initialTop - Glass.dp(activity, 20)) }
        main {
            assertEquals("从按钮起手滚动也不能误跳转", MoreTab.EXAMS, selected())
            list(page).smoothScrollBy(0, 0)
            list(page).setSelection(list(page).adapter.count - 1)
        }
        await { list(page).lastVisiblePosition == list(page).adapter.count - 1 && !list(page).isLayoutRequested }
        lateinit var target: View
        var expected = today
        await {
            descendants(list(page)).lastOrNull { it.contentDescription?.startsWith("查看日程：") == true }?.let {
                target = it; expected = LocalDate.parse(it.contentDescription.toString().substringAfterLast('，')); true
            } == true
        }
        val image = instrumentation.uiAutomation.takeScreenshot()!!
        java.io.File(activity.getExternalFilesDir(null), "exam-action-recycled.png").outputStream().use {
            image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        image.recycle()
        tap(target)
        await { selected() == MoreTab.AGENDA && settled(agenda) }
        main { assertEquals("复用的按钮应打开当前考试日期", expected, field(agenda, "day")); assertTrue(dialogs().isEmpty()) }
    }

    private fun tap(view: View) {
        await { activity.hasWindowFocus() && view.isShown && !view.isLayoutRequested }
        val location = IntArray(2)
        main { view.getLocationOnScreen(location) }
        val now = SystemClock.uptimeMillis()
        for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
            val event = android.view.MotionEvent.obtain(now, SystemClock.uptimeMillis(), action,
                location[0] + view.width / 2f, location[1] + view.height / 2f, 0)
            instrumentation.sendPointerSync(event); event.recycle()
        }
        instrumentation.waitForIdleSync()
    }

    @Test fun manualExamAppearsAndUntaggingRemovesItWithoutDeletingTheSchedule() {
        var id = 0L
        main {
            id = AppCore.agendaTasks.save(ManualAgenda(title = "自建考试样例", date = today.plusDays(2).toString(),
                startTime = "09:01", endTime = "11:02", tags = listOf("考试")))
            ids += id; AppCore.prefs.selectedSemester = current; openExams()
        }
        val page = examPage()
        await { texts(page).contains("自建考试样例") }
        main {
            AppCore.agendaTasks.save(AppCore.agendaTasks.find(id)!!.copy(tags = listOf("日程")))
            more.refreshRecord(MoreTab.EXAMS)
        }
        await { !texts(page).contains("自建考试样例") }
        main {
            assertNotNull(AppCore.agendaTasks.find(id))
            assertFalse(AppCore.exams.all().any { it.id == "manual:$id" })
        }
    }

    @Test fun defaultExamScopeUsesTheCurrentSemesterIndependentlyOfTheTimetable() {
        main {
            assertTrue(descendants(agenda).none { it.contentDescription == "本学期考试" })
            openExams()
        }
        val page = examPage()
        await { texts(page).contains("本学期考试样例") && !texts(page).contains("历史学期考试样例") }
        main { assertEquals(older, AppCore.prefs.selectedSemester) }
        main { AppCore.prefs.selectedSemester = "199901"; page.resume() }
        await { field(page, "loading") == false }
        main {
            assertTrue(texts(page).contains("本学期考试样例"))
            assertFalse(texts(page).contains("历史学期考试样例"))
        }
    }

    @Test fun examCardsSeparateCompletedAndUpcomingAndShowRemainingDaysAndSeat() {
        main {
            AppCore.prefs.selectedSemester = current
            val future = AppCore.exams.forSemester(current).single()
            AppCore.exams.replace(current, listOf(future, future.copy(id = "more400-ended", name = "已结束考试样例", date = today.minusDays(1).toString())))
            openExams()
        }
        val page = examPage()
        await { settled(page) && texts(page).contains("1 天") }
        main {
            val adapter = (list(page).adapter as android.widget.HeaderViewListAdapter).wrappedAdapter
            val phases = (0 until adapter.count).mapNotNull {
                (adapter.getItem(it) as? cn.wyu.timetable.ui.academic.AcademicListItem.Record)?.row?.section
            }
            assertEquals(listOf(cn.wyu.timetable.data.ExamPresentation.Phase.UPCOMING, cn.wyu.timetable.data.ExamPresentation.Phase.COMPLETED), phases)
            assertTrue(texts(page).containsAll(listOf("距离考试", "考场")))
            assertTrue(texts(page).any { it.contains("北主楼401") })
            assertTrue(texts(page).any { it.contains("12 号座") })
        }
        val image = instrumentation.uiAutomation.takeScreenshot()!!
        java.io.File(activity.getExternalFilesDir(null), "more400-exams-rich.png").outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }

    private fun openExams() { descendants(more).filterIsInstance<TextView>().single { it.contentDescription == "更多：考试" }.performClick() }
    private fun examPage(): AcademicRecordPage { lateinit var value: AcademicRecordPage; await { descendants(more).filterIsInstance<AcademicRecordPage>()
        .firstOrNull { it.tab == MoreTab.EXAMS }?.let { value = it; true } == true }; return value }
    private fun chooseSemester(page: View, code: String) {
        main { descendants(page).single { it.contentDescription?.startsWith("考试学期筛选") == true }.performClick() }
        await { dialogs().isNotEmpty() }
        main { val label = if (code.isEmpty()) "全部学期" else SemesterDiscovery.synthesizeLabel(code)
            descendants(dialogs().last().window!!.decorView).filterIsInstance<TextView>().single { it.text == label }.performClick() }
        await { dialogs().isEmpty() }
        await { field(requireNotNull(field(page, "rowMotion")), "running") == null && !list(page).isLayoutRequested }
    }
    private fun list(page: View) = descendants(page).filterIsInstance<ListView>().single()
    private fun records(page: View): List<String> {
        val adapter = (list(page).adapter as android.widget.HeaderViewListAdapter).wrappedAdapter
        return (0 until adapter.count).mapNotNull {
            (adapter.getItem(it) as? cn.wyu.timetable.ui.academic.AcademicListItem.Record)?.row
        }.filter { it.section == null }.map { it.title }
    }
    private fun selected() = field(more, "selected") as MoreTab
    private fun dialogs(): List<Dialog> {
        @Suppress("UNCHECKED_CAST") val refs = field(GlassDialog, "openDialogs") as List<java.lang.ref.WeakReference<Dialog>>
        return refs.mapNotNull { it.get()?.takeIf(Dialog::isShowing) }
    }
    private fun settled(view: View) = view.width > 0 && view.alpha == 1f && view.clipBounds == null
    private fun texts(view: View) = descendants(view).filterIsInstance<TextView>().map { it.text.toString() }
    private fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup)
        (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
    private fun field(value: Any, name: String) = value.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(value)
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun await(check: () -> Boolean) { val until = SystemClock.uptimeMillis() + 12_000
        while (SystemClock.uptimeMillis() < until) { var done = false; main { done = check() }; if (done) return; Thread.sleep(25) }; fail("考试页面等待超时") }
}
