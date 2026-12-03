package cn.wyu.timetable.ui

import android.animation.ValueAnimator
import android.content.Intent
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.R
import cn.wyu.timetable.data.AgendaEvent
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ExecutorService
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import cn.wyu.timetable.ui.agenda.AgendaPage

/** 在实际页面跨越时间边界，检查分区、颜色、相邻行以及中断后的最终状态。 */
@RunWith(AndroidJUnit4::class)
class AgendaStateMotionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private lateinit var activity: MainActivity
    private lateinit var page: AgendaPage
    private val saved = mutableMapOf<String, String>()
    private var durationScale = "1"
    private val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
    private val moving = listOf("课程状态过渡", "考试状态过渡", "自建日程状态过渡")

    @Before fun setUp() {
        AppCore.init(context)
        durationScale = shell("settings get global animator_duration_scale").trim()
        shell("settings put global animator_duration_scale 1")
        await { ValueAnimator.areAnimatorsEnabled() }
        listOf("themeMode", "examCheckedDate", "scheduleCheckedDate").forEach { saved[it] = AppCore.prefs.getString(it) }
        listOf("examCheckedDate", "scheduleCheckedDate").forEach { AppCore.prefs.putString(it, today.toString()) }
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
    }

    @After fun tearDown() {
        main { activity.finish(); saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) } }
        shell(if (durationScale == "null") "settings delete global animator_duration_scale"
            else "settings put global animator_duration_scale $durationScale")
    }

    @Test fun realBoundariesAnimateAllEventTypesAndTimeColorsInBothThemes() {
        for (night in listOf(false, true)) {
            attach(night)
            val now = System.currentTimeMillis()
            val events = fixture(now + 2_000L, now + 5_000L)
            install(events)
            await { sectionOf(moving.first()) == 2 }
            val rows = mutableMapOf<String, View>()
            main {
                assertNull(animator()) // 首次展示直接就位。
                (moving + "后续日程").forEach { rows[it] = row(it) }
            }
            observeTransition(1, if (night) "dark" else "light")
            observeTransition(0, if (night) "dark" else "light")
            main {
                moving.forEach { assertEquals(0, sectionOf(it)) }
                assertEquals(2, sectionOf("后续日程"))
                rows.forEach { (name, view) -> assertSame("跨状态和相邻行继续复用原视图", view, row(name)) }
            }
        }
    }

    @Test fun removedAgendaRowFadesOutAndDetachesWhenTheAnimationFinishes() {
        attach(false)
        val now = System.currentTimeMillis()
        val events = fixture(now + 60_000L, now + 120_000L)
        install(events)
        await { sectionOf("后续日程") == 2 }
        lateinit var outgoing: View
        main {
            outgoing = row("后续日程")
            update(events.dropLast(1))
        }
        await { animator() != null }
        main {
            val motion = animator()!!
            motion.pause()
            motion.currentPlayTime = 20L
            assertNotNull("被删除的行仍留在退场图层", outgoing.parent)
            assertTrue("退场行沿用淡出", outgoing.alpha < 1f && outgoing.translationY < 0f)
            motion.end()
            assertNull("退场完成后清理原行", outgoing.parent)
        }
    }

    @Test fun interruptedChangesAndDisabledAnimationsAlwaysLeaveTheCorrectFinalState() {
        attach(false)
        val now = System.currentTimeMillis()
        val events = fixture(now + 60_000L, now + 120_000L)
        install(events)
        await { sectionOf(moving.first()) == 2 }
        main { update(events.map { if (it.title in moving) it.copy(start = now - 60_000L) else it }) }
        await { animator() != null }
        main {
            animator()!!.pause()
            animator()!!.currentPlayTime = 90L
            update(events.map { if (it.title in moving) it.copy(start = now - 120_000L, end = now - 60_000L) else it })
        }
        await { animator() != null && sectionOf(moving.first()) == 0 }
        main {
            animator()!!.end()
            assertSettled(0)
        }
        shell("settings put global animator_duration_scale 0")
        await { !ValueAnimator.areAnimatorsEnabled() }
        main {
            update(events)
            assertNull(animator())
            assertSettled(2)
        }
    }

    private fun observeTransition(target: Int, theme: String) {
        await(7_000L) { sectionOf(moving.first()) == target &&
            animator()?.let { it.isRunning && it.currentPlayTime >= 35L } == true }
        main {
            val motion = animator()!!
            motion.pause()
            motion.currentPlayTime = 120L
            val from = activity.getColor(if (target == 1) R.color.accent else R.color.countdown_live)
            val to = activity.getColor(if (target == 1) R.color.countdown_live else R.color.on_surface_muted)
            moving.forEach { name ->
                val time = texts(row(name)).first()
                assertNotEquals("时间颜色应处于渐变中", from, time.currentTextColor)
                assertNotEquals("不能一开始就跳到目标颜色", to, time.currentTextColor)
                assertEquals(1f, row(name).alpha, 0f)
                assertEquals(1f, row(name).scaleY, 0f)
            }
            assertTrue("相邻区域的日程也应平滑让位", row("后续日程").translationY != 0f)
            val list = field(panes()[1]!!, "list") as View
            val next = row("后续日程")
            val rowPosition = IntArray(2); val listPosition = IntArray(2)
            next.getLocationInWindow(rowPosition); list.getLocationInWindow(listPosition)
            assertTrue("动画中容器必须容纳仍在旧位置的行", rowPosition[1] + next.height <= listPosition[1] + list.height)
        }
        val frame = CountDownLatch(1)
        main { page.postOnAnimation { frame.countDown() }; page.invalidate() }
        assertTrue(frame.await(2, TimeUnit.SECONDS))
        Thread.sleep(60L) // 等本帧提交到截图使用的显示缓冲区。
        instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
            File(context.getExternalFilesDir(null), "agenda-state-$theme-$target.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
        }
        main { animator()!!.end(); assertSettled(target) }
    }

    private fun attach(night: Boolean) {
        main {
            AppCore.prefs.themeMode = if (night) "dark" else "light"
            activity.applyThemeInPlace(night)
            page = AgendaPage(activity).apply { setBackgroundColor(activity.getColor(R.color.app_bg)) }
            activity.setContentView(page)
        }
        // 完成本地预读后使其回调失效，测试快照只在内存中存在，不改用户日程。
        (field(page, "executor") as ExecutorService).submit {}.get(5, TimeUnit.SECONDS)
        main { (field(page, "generation") as AtomicLong).incrementAndGet() }
    }

    private fun fixture(start: Long, end: Long): List<AgendaEvent> {
        fun event(title: String, from: Long, until: Long, exam: Boolean = false, manual: Long? = null) =
            AgendaEvent(today.toString(), title, "教学楼", from, until, exam, manualId = manual)
        return listOf(event("已完成日程", start - 120_000L, start - 60_000L),
            event(moving[0], start, end), event(moving[1], start, end, exam = true),
            event(moving[2], start, end, manual = -9876L),
            event("后续日程", end + 60_000L, end + 120_000L))
    }

    private fun install(events: List<AgendaEvent>) = main {
        panes().forEach { pane -> pane!!.javaClass.getDeclaredField("renderedDate").apply { isAccessible = true }.set(pane, null) }
        setEvents(events)
        page.prepareDate(today)
    }

    private fun update(events: List<AgendaEvent>) {
        setEvents(events)
        AgendaPage::class.java.getDeclaredMethod("renderList").apply { isAccessible = true }.invoke(page)
    }

    private fun setEvents(events: List<AgendaEvent>) {
        listOf("events" to events, "eventsByDate" to events.groupBy { it.date }).forEach { (name, value) ->
            AgendaPage::class.java.getDeclaredField(name).apply { isAccessible = true }.set(page, value)
        }
    }

    private fun assertSettled(phase: Int) {
        val color = activity.getColor(when (phase) { 0 -> R.color.on_surface_muted; 1 -> R.color.countdown_live; else -> R.color.accent })
        moving.forEach { name ->
            assertEquals(phase, sectionOf(name))
            assertEquals(color, texts(row(name)).first().currentTextColor)
            assertEquals(0f, row(name).translationY, 0f)
            assertEquals(1f, row(name).alpha, 0f)
        }
        assertNull(animator())
        assertEquals(0, (field(panes()[1]!!, "list") as View).minimumHeight)
    }

    private fun panes() = field(page, "panes") as Array<*>
    private fun animator() = field(field(panes()[1]!!, "motion")!!, "animator") as? ValueAnimator
    private fun row(name: String): View {
        val title = texts(field(panes()[1]!!, "list") as View).single { it.text.toString() == name }
        var view: View = title
        while (view.transitionName?.startsWith("agenda:") != true) view = view.parent as View
        return view
    }
    private fun sectionOf(name: String) = (row(name).parent as View).transitionName.substringAfterLast(':').toInt()
    private fun texts(view: View): List<TextView> = buildList {
        if (view is TextView) add(view)
        if (view is ViewGroup) (0 until view.childCount).forEach { addAll(texts(view.getChildAt(it))) }
    }
    private fun field(target: Any, name: String): Any? = target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun await(timeout: Long = 5_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeout
        while (System.currentTimeMillis() < deadline) {
            var met = false
            main { met = runCatching(condition).getOrDefault(false) }
            if (met) return
            Thread.sleep(15L)
        }
        main { assertTrue("日程状态或动效没有按时更新", condition()) }
    }
    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command)).use { String(it.readBytes()) }
}
