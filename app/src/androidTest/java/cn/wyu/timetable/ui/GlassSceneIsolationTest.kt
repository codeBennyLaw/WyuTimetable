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
import android.view.ViewTreeObserver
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
import cn.wyu.timetable.ui.timetable.TimetablePage
import cn.wyu.timetable.ui.timetable.WeekPager
import cn.wyu.timetable.ui.agenda.AgendaPage
import cn.wyu.timetable.ui.dialog.DialogFrostedColumn
import cn.wyu.timetable.ui.dialog.DialogOrigin
import cn.wyu.timetable.ui.dialog.DialogOriginMotion
import cn.wyu.timetable.ui.dialog.GlassActionFrame
import cn.wyu.timetable.ui.dialog.GlassDialog

/** 采样不能借小玻璃的画布重入整页，也不能提前消费页面待绘制的子项。 */
@RunWith(AndroidJUnit4::class)
@androidx.test.filters.SdkSuppress(minSdkVersion = 33)
class GlassSceneIsolationTest {
    @Test fun agendaEditorSamplesContentWithoutNavigationGlassAndItsChildKeepsTheImmediateParent() {
        val row = cn.wyu.timetable.data.ManualAgenda(title = "日程内容层验收", date = LocalDate.now(ZoneId.of("Asia/Shanghai")).toString(),
            startTime = "09:00", endTime = "10:00", location = "测试地点", tags = listOf("课程", "实验"))
        val id = AppCore.agendaTasks.save(row)
        try {
            main { AgendaPage.discardPrewarm(); (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.AGENDA) }
            await { descendants(activity.window.decorView).filterIsInstance<TextView>().any { it.text.toString() == row.title } &&
                !(field(activity, "pageTransition") as PageTransitions).isTransitioning }
            main {
                val title = descendants(activity.window.decorView).filterIsInstance<TextView>().first { it.text.toString() == row.title }
                val entry = title.parent.parent as ViewGroup
                (0 until entry.childCount).map(entry::getChildAt).single { it.contentDescription == "编辑日程" }.performClick()
            }
            await { dialogs().size == 1 && panel(dialogs().single()).alpha == 1f }
            val root = dialogs().single()
            main {
                val page = field(activity, "agendaPage") as AgendaPage
                val source = page.dialogContentSource()
                assertTrue("日程内容取样不能再包含导航或悬浮玻璃", descendants(source).none { it is com.qmdeve.liquidglass.widget.LiquidGlassView })
                assertSame(source, field(panel(root), "customSource"))
                val column = descendants(root.window!!.decorView).filterIsInstance<DialogFrostedColumn>().single()
                descendants(root.window!!.decorView).filterIsInstance<GlassActionFrame>().forEach { frame ->
                    assertSame("表单按钮只取样当前弹窗内容", column, (field(frame, "dialogSurface") as java.lang.ref.WeakReference<*>).get())
                }
            }
            instrumentation.uiAutomation.takeScreenshot()!!.let { image ->
                try { java.io.File(activity.getExternalFilesDir(null), "agenda-own-content.png").outputStream().use {
                    image.compress(Bitmap.CompressFormat.PNG, 100, it)
                } } finally { image.recycle() }
            }
            main { descendants(root.window!!.decorView).filterIsInstance<android.widget.Button>().single { it.text.toString() == "09:00" }.performClick() }
            await { dialogs().size == 2 && panel(dialogs().last()).alpha == 1f }
            main {
                assertSame("第二层仍取样直接父弹窗", field(root, "scene"), field(panel(dialogs().last()), "customSource"))
                GlassDialog.dismiss(dialogs().last())
            }
            await { dialogs().size == 1 && GlassDialog.canInteract(panel(root)) }
            main {
                descendants(root.window!!.decorView).filterIsInstance<android.widget.EditText>().single { it.text.toString() == row.title }
                    .setText("日程内容层保存验收")
                descendants(root.window!!.decorView).filterIsInstance<TextView>().single { it.text.toString() == "保存" }.performClick()
            }
            await { !root.isShowing && AppCore.agendaTasks.find(id)?.title == "日程内容层保存验收" }
        } finally { main { dialogs().asReversed().forEach { it.dismiss() } }; AppCore.agendaTasks.delete(id) }
    }

    @Test fun unchangedSceneSamplesAreReusedWhileContentAndHostMovementRemainLive() {
        var samples = 0
        lateinit var source: GlassSceneLayout
        lateinit var host: View
        lateinit var paint: View
        var backend: LiquidGlassimpl? = null
        var dialog: android.app.Dialog? = null
        main {
            source = object : GlassSceneLayout(activity) {
                override fun drawGlassSource(canvas: Canvas) { samples++; super.drawGlassSource(canvas) }
            }.apply { setBackgroundColor(Color.RED) }
            paint = View(activity).apply { setBackgroundColor(Color.RED) }
            source.addView(paint, FrameLayout.LayoutParams(-1, -1))
            activity.addContentView(source, FrameLayout.LayoutParams(-1, -1))
            host = object : View(activity) {
                override fun onDraw(canvas: Canvas) { backend?.draw(canvas) }
            }
            activity.addContentView(host, FrameLayout.LayoutParams(120, 100).apply { leftMargin = 150; topMargin = 300 })
        }
        try {
            await { source.getGlassSourceRevision() > 0 && host.width > 0 }
            main { dialog = GlassDialog.show(activity, "场景合成检查", message = "保持真实背景更新", negative = null, positive = "关闭") }
            await { panel(dialog!!).alpha == 1f }
            main {
                source.getGlassSourceRevision()
                backend = LiquidGlassimpl(host, source, Config().apply {
                    configure(Config.Overrides().noFilter())
                    SURFACE_ALPHA = 1f; TINT_ALPHA = 0f; REFRACTION_OFFSET = 0f; BLUR_RADIUS = .01f
                })
                repeat(12) { backend!!.onPreDraw() }
                assertEquals("同一静止场景不能因其他窗口逐帧动画而重复采样", 1, samples)
                host.invalidate()
            }
            Thread.sleep(150)
            val before = pixel(host)
            var revision = 0L
            main { revision = source.getGlassSourceRevision(); paint.setBackgroundColor(Color.BLUE) }
            await { source.getGlassSourceRevision() > revision }
            main { backend!!.onPreDraw(); host.invalidate() }
            Thread.sleep(150)
            val after = pixel(host)
            assertTrue("场景更新后真实像素必须及时传播", Color.red(before) > Color.red(after) + 80 && Color.blue(after) > Color.blue(before) + 80)
            main {
                backend!!.onPreDraw()
                val previous = samples
                repeat(12) { backend!!.onPreDraw() }
                assertEquals("新的静止画面也只需取样一次", previous, samples)
                host.translationX = 24f
                backend!!.onPreDraw()
                assertEquals("控件移动后重新计算取样坐标", previous + 1, samples)
                dialog!!.dismiss()
                source.getGlassSourceRevision()
            }
        } finally { main { dialog?.dismiss(); backend?.dispose(); (host.parent as? ViewGroup)?.removeView(host); (source.parent as? ViewGroup)?.removeView(source) } }
    }

    private fun pixel(view: View): Int {
        val point = IntArray(2)
        main { view.getLocationInWindow(point) }
        val frame = windowFrame()
        return try { frame.getPixel(point[0] + view.width / 2, point[1] + view.height / 2) } finally { frame.recycle() }
    }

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

    @Test fun returnMidframesStayUniformAfterDialogsOnEveryPage() {
        val dock = field(activity, "pill") as BottomPillBar
        val transition = field(activity, "pageTransition") as PageTransitions
        for (source in BottomPillBar.Tab.entries) {
            main { dock.onTab!!(source) }
            await { !transition.isTransitioning }
            lateinit var popup: android.app.Dialog
            if (source == BottomPillBar.Tab.TIMETABLE) {
                main { grid().onCourseClick!!.invoke(courses().first()) }
                await { dialogs().size == 1 }
                main { popup = dialogs().single() }
            } else main {
                popup = GlassDialog.show(activity, "绘制检查", message = "检查关窗后切回课表的中间帧", negative = null)
            }
            await { panel(popup).alpha == 1f }
            main { GlassDialog.dismiss(popup) }
            await { !popup.isShowing }
            if (source == BottomPillBar.Tab.TIMETABLE) {
                main { dock.onTab!!(BottomPillBar.Tab.SETTINGS) }
                await { !transition.isTransitioning }
            }
            val frozen = CountDownLatch(1)
            lateinit var listener: ViewTreeObserver.OnPreDrawListener
            main {
                listener = ViewTreeObserver.OnPreDrawListener {
                    if (timetable.visibility == View.VISIBLE && timetable.alpha > .92f && timetable.alpha < 1f) {
                        transition.cancel()
                        timetable.viewTreeObserver.removeOnPreDrawListener(listener)
                        frozen.countDown()
                    }
                    true
                }
                timetable.viewTreeObserver.addOnPreDrawListener(listener)
                dock.onTab!!(BottomPillBar.Tab.TIMETABLE)
            }
            assertTrue("必须采到切回时尚未完成的淡入帧", frozen.await(6, TimeUnit.SECONDS))
            for (opacity in listOf(.25f, .6f, .92f, .98f)) {
                main { timetable.alpha = opacity }
                val frame = windowFrame()
                try {
                    val areas = mutableListOf<RectF>()
                    main { courses().forEach { course ->
                        areas += DialogOrigin(grid()) { grid().courseCardBounds(course) }
                            .boundsIn(activity.window.decorView)!!
                    } }
                    var largest = 0
                    areas.forEach { area ->
                        // 文字从内缩5dp处开始；沿两侧留白取样，窄屏换行字色不应被误判为横向阴影。
                        val inset = minOf(Glass.dp(activity, 2).toFloat(), area.width() / 4f)
                        for (x in listOf(area.left + inset, area.right - inset)) {
                            val upper = frame.getPixel(x.toInt(), (area.top + area.height() * .55f).toInt())
                            val lower = frame.getPixel(x.toInt(), (area.top + area.height() * .85f).toInt())
                            largest = maxOf(largest, kotlin.math.abs(Color.red(upper) - Color.red(lower)),
                                kotlin.math.abs(Color.green(upper) - Color.green(lower)), kotlin.math.abs(Color.blue(upper) - Color.blue(lower)))
                        }
                    }
                    instrumentation.sendStatus(2, android.os.Bundle().apply { putString("opacity-$source-$opacity", "card color difference=$largest") })
                    assertTrue("$source/$opacity：淡入中间帧不能出现横向阴影，色差=$largest", largest <= 5)
                } finally { frame.recycle() }
            }
            main {
                val entries = field(transition, "entries") as Map<*, *>
                entries.forEach { (view, entry) ->
                    val motion = field(entry!!, "motion") as DialogOriginMotion
                    if (view === timetable) motion.showImmediately()
                    else { motion.hide(); (view as View).visibility = View.INVISIBLE }
                }
            }
        }
    }

    @Test fun scrolledSettingsFadesAsOneSurfaceWithoutClippingOrRepeatedAlpha() {
        val dock = field(activity, "pill") as BottomPillBar
        main { dock.onTab!!(BottomPillBar.Tab.SETTINGS) }
        await { !(field(activity, "pageTransition") as PageTransitions).isTransitioning }
        val page = field(activity, "settingsPage") as SettingsPage
        await { (field(page, "column") as View).alpha == 1f }
        main { page.scrollTo(0, page.getChildAt(0).height) }
        await { page.scrollY > 0 }
        val opaque = windowFrame()
        main { page.alpha = .5f }
        val faded = windowFrame()
        main { page.alpha = 0f }
        val clear = windowFrame()
        try {
            var changed = 0; var points = 0
            for (y in (opaque.height * .2f).toInt() until (opaque.height * .7f).toInt() step 17) {
                for (x in (opaque.width * .1f).toInt() until (opaque.width * .9f).toInt() step 17) {
                    val a = opaque.getPixel(x, y); val b = clear.getPixel(x, y); val actual = faded.getPixel(x, y)
                    val fraction = 127f / 255f
                    val channels = listOf(Color.red(a) to Color.red(b), Color.green(a) to Color.green(b), Color.blue(a) to Color.blue(b))
                    val observed = listOf(Color.red(actual), Color.green(actual), Color.blue(actual))
                    points++
                    if (channels.indices.any { kotlin.math.abs(observed[it] - (channels[it].first * fraction + channels[it].second * (1f - fraction))) > 7f }) changed++
                }
            }
            assertTrue("滚动后仍须整页统一淡出，不能裁掉视口或对子项重复叠加透明度：$changed/$points", changed <= points / 100)
        } finally { main { page.alpha = 1f }; opaque.recycle(); faded.recycle(); clear.recycle() }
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
