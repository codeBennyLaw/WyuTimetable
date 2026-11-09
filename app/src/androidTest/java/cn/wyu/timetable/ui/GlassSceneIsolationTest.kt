package cn.wyu.timetable.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.Course
import cn.wyu.timetable.data.SemesterInfo
import cn.wyu.timetable.data.StoredCourse
import com.qmdeve.liquidglass.Config
import com.qmdeve.liquidglass.GlassSource
import com.qmdeve.liquidglass.impl.LiquidGlassimpl
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** 采样不能借小玻璃的画布重入整页，也不能提前消费页面待绘制的子项。 */
@RunWith(AndroidJUnit4::class)
@androidx.test.filters.SdkSuppress(minSdkVersion = 33)
class GlassSceneIsolationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MainActivity
    private val saved = mutableMapOf<String, String>()
    private val semester = "999304"
    private lateinit var timetable: TimetablePage
    private var ownsFixture = false

    @Before fun setUp() {
        main {
            assertNull(AppCore.courses.semesterLabel(semester))
            ownsFixture = true
            listOf("selectedSemester", "themeMode", "lastWeek:$semester", "examCheckedDate", "scheduleCheckedDate").forEach {
                saved[it] = AppCore.prefs.getString(it)
            }
            listOf("examCheckedDate", "scheduleCheckedDate").forEach {
                AppCore.prefs.putString(it, LocalDate.now(ZoneId.of("Asia/Shanghai")).toString())
            }
            AppCore.courses.upsertSemester(SemesterInfo(semester, "阴影残留检查", true, 2, 0))
            val monday = LocalDate.of(2042, 3, 3)
            for (day in listOf(1, 3, 4, 5)) AppCore.courses.insert(StoredCourse(
                semester = semester, week = 1, dayOfWeek = day, periodStart = 1, periodEnd = 2,
                periods = setOf(1, 2), name = "卡片$day", teacher = "测试教师", location = "测试教室",
                date = monday.plusDays((day - 1).toLong()).toString()))
            AppCore.courses.saveWeekDates(semester, 1, (1..7).map { it to monday.plusDays((it - 1).toLong()).toString() })
            AppCore.prefs.selectedSemester = semester
            AppCore.prefs.setLastWeek(semester, 1)
        }
        activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        main { timetable = field(activity, "timetablePage") as TimetablePage }
        await { Glass.scene()?.width ?: 0 > 0 && courses().size == 4 && (field(timetable, "column") as View).alpha == 1f }
    }

    @After fun tearDown() = main {
        dialogs().forEach { it.dismiss() }
        activity.finish()
        if (ownsFixture) {
            AppCore.courses.deleteSemesterCourses(semester)
            AppCore.db.writableDatabase.delete("week_dates", "semester = ?", arrayOf(semester))
            AppCore.courses.deleteSemesters(listOf(semester))
        }
        saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
    }

    @Test fun localActionAndDockSourcesAlsoKeepSamplingOutOfTheirDrawCycle() {
        val dock = field(activity, "pill") as BottomPillBar
        val targets = mutableListOf<Pair<ViewGroup, BottomPillBar.Tab>>()
        main {
            targets += (field(timetable, "column") as ViewGroup) to BottomPillBar.Tab.TIMETABLE
            targets += (dock.parent as ViewGroup) to BottomPillBar.Tab.AGENDA
            dock.onTab!!(BottomPillBar.Tab.AGENDA)
        }
        await { (field(activity, "agendaPage") as? View)?.alpha == 1f && !(field(activity, "pageTransition") as PageTransitions).isTransitioning }
        main { targets += (field(field(activity, "agendaPage")!!, "pager") as ViewGroup) to BottomPillBar.Tab.AGENDA }
        for ((source, tab) in targets) {
            main { dock.onTab!!(tab) }
            await { !(field(activity, "pageTransition") as PageTransitions).isTransitioning }
            var draws = 0
            lateinit var probe: View
            lateinit var host: View
            main {
                probe = object : View(activity) { override fun onDraw(canvas: Canvas) { draws++; canvas.drawColor(Color.GREEN) } }
                probe.layout(0, 0, 150, 500)
                source.overlay.add(probe)
                host = View(activity)
                activity.addContentView(host, FrameLayout.LayoutParams(100, 80).apply { topMargin = 300 })
            }
            main { source.invalidate() }
            await { draws > 0 && host.width > 0 }
            main {
                val before = draws
                probe.invalidate()
                val capture = LiquidGlassimpl(host, source, Config())
                try {
                    capture.onSizeChanged(100, 80)
                    repeat(3) { capture.onPreDraw() }
                    assertEquals("${source.javaClass.simpleName} 不应被按钮或液滴重入绘制", before, draws)
                } finally { capture.dispose(); source.overlay.remove(probe); (host.parent as ViewGroup).removeView(host) }
            }
        }
    }

    @Test fun actualCourseCardsKeepTheirPixelsAfterScrolledDialogsAndTabRoundTrips() {
        for (dark in listOf(false, true)) {
            main { activity.applyThemeInPlace(dark) }
            // 主题动画完成后取基线，不能把主题过渡当成残留阴影。
            Thread.sleep(450)
            for (mode in 0..2) {
                val before = windowFrame()
                main { grid().onCourseClick!!.invoke(courses().first { it.dayOfWeek == 1 }) }
                await { dialogs().size == 1 && panel(dialogs().single()).alpha == 1f }
                if (mode > 0) {
                    main { descendants(dialogs().single().window!!.decorView).filterIsInstance<TextView>().single { it.text == "编辑" }.performClick() }
                    await { dialogs().size == 2 && panel(dialogs().last()).alpha == 1f }
                    lateinit var editor: android.app.Dialog
                    lateinit var scroll: ScrollView
                    main {
                        editor = dialogs().last()
                        scroll = descendants(editor.window!!.decorView).filterIsInstance<ScrollView>().single()
                        assertTrue("编辑课程必须确实能滚动，不能空测", scroll.canScrollVertically(1))
                        scroll.scrollTo(0, scroll.getChildAt(0).height)
                    }
                    await { scroll.scrollY > 0 && !scroll.canScrollVertically(1) }
                    // 等到编辑窗口自己的滚动内容和模糊边缘已经提交到 GPU，再关窗。
                    // 只调用 scrollBy 后立刻关闭，可能根本没有画出带滚动条的那一帧。
                    windowFrame(editor.window!!).recycle()
                }
                main {
                    when (mode) {
                        0 -> (panel(dialogs().single()).parent as View).performClick()
                        1 -> descendants(dialogs().last().window!!.decorView).filterIsInstance<TextView>().single { it.text == "取消" }.performClick()
                        else -> dialogs().first().dismiss()
                    }
                }
                if (mode == 1) {
                    await { dialogs().size == 1 }
                    main { (panel(dialogs().single()).parent as View).performClick() }
                }
                await { dialogs().isEmpty() }
                val dock = field(activity, "pill") as BottomPillBar
                for (tab in listOf(BottomPillBar.Tab.SETTINGS, BottomPillBar.Tab.AGENDA, BottomPillBar.Tab.TIMETABLE)) {
                    main { dock.onTab!!(tab) }
                    await { !(field(activity, "pageTransition") as PageTransitions).isTransitioning }
                }
                val after = windowFrame()
                try {
                    val areas = mutableListOf<RectF>()
                    main {
                        val location = IntArray(2); grid().getLocationInWindow(location)
                        courses().forEach { course -> areas += grid().courseCardBounds(course)!!.apply {
                            offset(location[0].toFloat(), location[1].toFloat()); inset(10f, 10f)
                        } }
                    }
                    var changed = 0; var points = 0
                    areas.forEach { area ->
                        for (y in area.top.toInt() until area.bottom.toInt() step 5) for (x in area.left.toInt() until area.right.toInt() step 5) {
                            val a = before.getPixel(x, y); val b = after.getPixel(x, y); points++
                            if (maxOf(kotlin.math.abs(Color.red(a) - Color.red(b)), kotlin.math.abs(Color.green(a) - Color.green(b)),
                                kotlin.math.abs(Color.blue(a) - Color.blue(b))) > 12) changed++
                        }
                    }
                    assertTrue("实际卡片不能出现横向暗层 dark=$dark mode=$mode: $changed/$points", changed <= points / 100)
                    if (dark && mode == 2) {
                        val directory = instrumentation.targetContext.getExternalFilesDir(null)!!
                        java.io.File(directory, "shadow-strip-before.png").outputStream().use { before.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        java.io.File(directory, "shadow-strip-after.png").outputStream().use { after.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    }
                } finally { before.recycle(); after.recycle() }
            }
        }
    }

    @Test fun sampledSceneUsesCurrentLiveContentAndStopsDrawingWhenIdle() {
        lateinit var source: ViewGroup
        lateinit var probe: View
        lateinit var replay: View
        var color = Color.MAGENTA
        var draws = 0
        main {
            source = Glass.scene()!!
            probe = object : View(activity) {
                override fun onDraw(canvas: Canvas) { draws++; canvas.drawColor(color) }
            }
            source.addView(probe, FrameLayout.LayoutParams(120, 120).apply { leftMargin = 250; topMargin = 500 })
            replay = object : View(activity) {
                override fun onDraw(canvas: Canvas) { (source as GlassSource).drawGlassSource(canvas) }
            }
            activity.addContentView(replay, ViewGroup.LayoutParams(-1, -1))
        }
        await { draws > 0 && replay.width > 0 }
        try {
            for (next in listOf(Color.MAGENTA, Color.CYAN, Color.YELLOW)) {
                main { color = next; probe.invalidate(); replay.invalidate() }
                val frame = windowFrame()
                try {
                    val location = IntArray(2)
                    main { probe.getLocationInWindow(location) }
                    assertEquals("采样引用必须随真实内容更新，不能是旧快照", next, frame.getPixel(location[0] + 60, location[1] + 60))
                } finally { frame.recycle() }
            }
            var restingDraws = 0
            main { restingDraws = draws }
            Thread.sleep(220)
            main { assertEquals("采样边界不能自发触发刷新循环", restingDraws, draws) }
        } finally { main { source.removeView(probe); (replay.parent as ViewGroup).removeView(replay) } }
    }

    private fun windowFrame(window: android.view.Window = activity.window): Bitmap {
        lateinit var frame: Bitmap
        val done = CountDownLatch(1)
        var result = -1
        main {
            val decor = window.decorView
            frame = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
            val handler = Handler(Looper.getMainLooper())
            decor.viewTreeObserver.registerFrameCommitCallback {
                handler.post { PixelCopy.request(window, frame, { result = it; done.countDown() }, handler) }
            }
            decor.invalidate()
        }
        assertTrue(done.await(5, TimeUnit.SECONDS)); assertEquals(PixelCopy.SUCCESS, result)
        return frame
    }

    private fun grid() = (field(timetable, "pager") as WeekPager).currentGrid
    @Suppress("UNCHECKED_CAST") private fun courses() = field(grid(), "courses") as List<Course>
    private fun dialogs(): List<android.app.Dialog> {
        val list = GlassDialog.javaClass.getDeclaredField("openDialogs").apply { isAccessible = true }.get(GlassDialog) as List<*>
        return list.mapNotNull { (it as java.lang.ref.WeakReference<*>).get() as? android.app.Dialog }.filter { it.isShowing }
    }
    private fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
    private fun panel(dialog: android.app.Dialog) = descendants(dialog.window!!.decorView).filterIsInstance<DialogFrostedColumn>().single().parent as View
    private fun field(value: Any, name: String) = value.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(value)

    @Test fun pageSamplingDoesNotConsumeDirtyChildrenOrEnterScrollDrawing() {
        lateinit var source: ViewGroup
        lateinit var probe: View
        lateinit var host: View
        var draws = 0
        main {
            source = Glass.scene()!!
            probe = object : View(activity) {
                override fun onDraw(canvas: Canvas) { draws++; canvas.drawColor(android.graphics.Color.GREEN) }
            }
            source.addView(probe, ViewGroup.LayoutParams(180, 600))
            host = View(activity)
            activity.addContentView(host, FrameLayout.LayoutParams(100, 80).apply { topMargin = 300 })
        }
        await { draws > 0 && host.width > 0 }
        main {
            val before = draws
            probe.invalidate()
            val capture = LiquidGlassimpl(host, source, Config().apply { CONTRAST = 1f; WHITE_POINT = 1f; CHROMA_MULTIPLIER = 1f })
            try {
                capture.onSizeChanged(host.width, host.height)
                repeat(3) { capture.onPreDraw() }
                assertEquals("窄玻璃采样不可重画或提前消费页面脏子项", before, draws)
            } finally { capture.dispose() }
        }
    }

    private fun main(action: () -> Unit) = instrumentation.runOnMainSync(action)
    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 12000
        while (SystemClock.uptimeMillis() < deadline) {
            var ready = false; main { ready = condition() }; if (ready) return
            Thread.sleep(15)
        }
        fail("等待真实页面绘制超时")
    }
}
