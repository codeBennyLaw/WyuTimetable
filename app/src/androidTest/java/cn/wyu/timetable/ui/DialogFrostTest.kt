package cn.wyu.timetable.ui

import android.app.Dialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RenderNode
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.EditText
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.R
import cn.wyu.timetable.data.PrefsRepository
import cn.wyu.timetable.data.StoredCourse
import cn.wyu.timetable.update.ReleaseUpdates
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.lang.ref.WeakReference
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import cn.wyu.timetable.ui.timetable.CourseEditDialog
import cn.wyu.timetable.ui.agenda.AgendaEditDialog
import cn.wyu.timetable.ui.agenda.AgendaTagChip
import cn.wyu.timetable.ui.dialog.CalendarDatePicker
import cn.wyu.timetable.ui.dialog.DialogFrostedColumn
import cn.wyu.timetable.ui.dialog.GlassActionFrame
import cn.wyu.timetable.ui.dialog.GlassDialog
import cn.wyu.timetable.ui.updates.ReleaseMarkdown
import cn.wyu.timetable.ui.updates.UpdatePrompt

/** 用真实 GPU 截图检查边缘扩散，单纯的透明渐变无法通过此检查。 */
@RunWith(AndroidJUnit4::class)
class DialogFrostTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private lateinit var activity: MainActivity
    private var dialog: Dialog? = null
    private val saved = mutableMapOf<String, String>()

    @Before fun setUp() {
        main {
            listOf("themeMode", "appFontPercent").forEach { saved[it] = AppCore.prefs.getString(it) }
            listOf("examCheckedDate", "scheduleCheckedDate").forEach {
                saved[it] = AppCore.prefs.getString(it)
                AppCore.prefs.putString(it, LocalDate.now(ZoneId.of("Asia/Shanghai")).toString())
            }
        }
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
    }

    @Test fun courseEditorScrollEdgesRetainThePanelColorInBothThemesAndLargeText() {
        val course = StoredCourse(semester = "202601", week = 5, dayOfWeek = 5,
            periodStart = 3, periodEnd = 4, periods = setOf(3, 4), name = "MySQL数据库设计与应用",
            teacher = "王柱", location = "北主楼401", date = "2026-10-16", assessmentMethod = "考查")
        listOf("dark" to 100, "light" to 100, "dark" to PrefsRepository.MAX_FONT_PERCENT).forEach { (mode, font) ->
            lateinit var column: DialogFrostedColumn
            lateinit var scroll: ScrollView
            main {
                AppCore.prefs.themeMode = mode
                AppCore.prefs.appFontPercent = font
                activity.applyThemeInPlace(mode == "dark")
                val detail = CourseEditDialog.create(activity, course.semester, course) {}
                descendants(detail.window!!.decorView).filterIsInstance<TextView>().single { it.text == "编辑" }.performClick()
                dialog = dialogs().last()
                val views = descendants(dialog!!.window!!.decorView)
                assertNotNull(views.filterIsInstance<TextView>().firstOrNull { it.text == "编辑课程" })
                column = views.filterIsInstance<DialogFrostedColumn>().single()
                scroll = views.filterIsInstance<ScrollView>().single()
            }
            Thread.sleep(450)
            awaitSettled {
                val panel = column.parent as View
                panel.alpha == 1f && panel.scaleX == 1f && panel.scaleY == 1f &&
                    panel.translationX == 0f && panel.translationY == 0f
            }
            val original = column.background
            val base = activity.getColor(R.color.dialog_surface) or (0xFF shl 24)
            val position = IntArray(2)
            main {
                assertEquals("打开表单时未滚动", 0, scroll.scrollY)
                column.setBackgroundColor(base)
                column.getLocationOnScreen(position)
            }
            val before = position.clone()
            Thread.sleep(400)
            main {
                column.getLocationOnScreen(position)
                assertArrayEquals("替换为不透明测试底色不应移动面板", before, position)
            }
            val bitmap = screenshot()
            File(context.getExternalFilesDir(null), "layers-chrome-$mode-$font-check.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            main {
                fun distance(color: Int) = abs(Color.red(color) - Color.red(base)) +
                    abs(Color.green(color) - Color.green(base)) + abs(Color.blue(color) - Color.blue(base))
                val top = bitmap.getPixel(position[0] + column.width / 2, position[1] + Glass.dp(activity, 5))
                val bottom = bitmap.getPixel(position[0] + column.width / 2, position[1] + column.height - Glass.dp(activity, 5))
                assertTrue("$mode/$font 初始顶端应保持原色", distance(top) <= 3)
                assertTrue("$mode/$font 有溢出内容时底部也不整片着色", distance(bottom) <= 3)
                val body = bitmap.getPixel(position[0] + Glass.dp(activity, 5), position[1] + (scroll.top + scroll.bottom) / 2)
                assertEquals("中间正文不增加遮罩", base, body)
                bitmap.recycle()
                column.background = original
            }
            Thread.sleep(250)
            fun capture(state: String) {
                val bitmap = screenshot()
                File(context.getExternalFilesDir(null), "course-editor-chrome-$mode-$font-$state.png").outputStream().use {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                bitmap.recycle()
            }
            capture("start")
            main { scroll.scrollTo(0, scroll.getChildAt(0).height) }
            Thread.sleep(300)
            capture("scrolled")
            main {
                val action = descendants(dialog!!.window!!.decorView).filterIsInstance<TextView>().single { it.text == "保存" }
                assertTrue(action.isShown)
                val surface = action.parent as GlassActionFrame
                val row = surface.parent as ViewGroup
                assertEquals(Glass.dp(activity, 10), surface.top)
                assertEquals(Glass.dp(activity, 10), row.height - surface.bottom)
                dialogs().forEach { it.dismiss() }
            }
        }
    }

    @After fun tearDown() = main {
        dialogs().forEach { it.dismiss() }
        activity.finish()
        saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
    }

    @Test fun draggingCourseFieldsPastEitherViewportEdgeKeepsTheWholeFieldAboveTheChrome() {
        val course = StoredCourse(semester = "202601", week = 5, dayOfWeek = 5,
            periodStart = 1, periodEnd = 2, periods = setOf(1, 2), name = "软件测试技术", teacher = "样例教师",
            location = "北主楼605", date = "2026-12-18", assessmentMethod = "考查")
        for (mode in listOf("dark", "light")) {
            lateinit var scroll: ScrollView
            lateinit var column: DialogFrostedColumn
            lateinit var fields: List<EditText>
            main {
                AppCore.prefs.themeMode = mode
                activity.applyThemeInPlace(mode == "dark")
                val detail = CourseEditDialog.create(activity, course.semester, course) {}
                descendants(detail.window!!.decorView).filterIsInstance<TextView>().single { it.text == "编辑" }.performClick()
                dialog = dialogs().last()
                val views = descendants(dialog!!.window!!.decorView)
                scroll = views.filterIsInstance<ScrollView>().single()
                column = views.filterIsInstance<DialogFrostedColumn>().single()
                fields = views.filterIsInstance<EditText>()
                fields.forEach { it.showSoftInputOnFocus = false }
            }
            awaitSettled { (column.parent as View).let { it.alpha == 1f && it.scaleX == 1f && it.scaleY == 1f &&
                it.translationX == 0f && it.translationY == 0f && dialog!!.window!!.decorView.hasWindowFocus() } }
            for (bottom in listOf(true, false)) {
                val field = if (bottom) fields.last() else fields.first()
                val frame = field.parent as GlassFieldFrame
                val position = IntArray(2)
                main {
                    if (bottom) scroll.scrollTo(0, scroll.getChildAt(0).height)
                    else {
                        val bounds = Rect(0, 0, frame.width, frame.height)
                        (scroll.getChildAt(0) as ViewGroup).offsetDescendantRectToMyCoords(frame, bounds)
                        scroll.scrollTo(0, scroll.getChildAt(0).top + bounds.top - Glass.dp(activity, 8))
                    }
                    field.overlay.add(android.graphics.drawable.ColorDrawable(Color.GREEN).apply {
                        setBounds(0, 0, field.width, field.height)
                    })
                }
                Thread.sleep(300)
                main { field.getLocationOnScreen(position) }
                val x = position[0] + field.paddingLeft + field.paint.measureText(field.text.take(2).toString()) / 2f
                val y = position[1] + field.height / 2f
                val down = SystemClock.uptimeMillis()
                fun send(action: Int, dy: Float = 0f) {
                    val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y + dy, 0)
                    event.source = InputDevice.SOURCE_TOUCHSCREEN
                    instrumentation.sendPointerSync(event); event.recycle()
                }
                send(MotionEvent.ACTION_DOWN)
                try {
                    Thread.sleep(android.view.ViewConfiguration.getLongPressTimeout().toLong() + 80)
                    main {
                        assertTrue("按压应到达真实输入框 $mode/$bottom", frame.scaleX != 1f)
                    }
                    val displacement = Glass.dp(activity, if (bottom) 100 else -100).toFloat()
                    send(MotionEvent.ACTION_MOVE, displacement)
                    awaitSettled { abs(frame.translationY) > Glass.dp(activity, 8) }
                    var sampleY = 0
                    var sampleX = 0
                    main {
                        column.getLocationOnScreen(position)
                        sampleY = position[1] + if (bottom) scroll.bottom + Glass.dp(activity, 1) else scroll.top - Glass.dp(activity, 1)
                        field.getLocationOnScreen(position)
                        sampleX = position[0] + field.width / 2
                        if (bottom) sampleY = position[1] + (field.height * frame.scaleY).toInt() - Glass.dp(activity, 3)
                    }
                    var actual = 0
                    for (attempt in 0..7) {
                        Thread.sleep(80)
                        val bitmap = screenshot()
                        actual = bitmap.getPixel(sampleX, sampleY)
                        bitmap.recycle()
                        if (actual == Color.GREEN) break
                    }
                    assertEquals("$mode/$bottom 拖出滚动边缘的真实输入框仍应完整清晰", Color.GREEN, actual)
                } finally { send(MotionEvent.ACTION_CANCEL) }
                awaitSettled { frame.translationY == 0f && frame.scaleY == 1f }
                main {
                    field.overlay.clear()
                    assertEquals(0f, frame.translationZ, 0f)
                }
            }
            main { dialogs().forEach { it.dismiss() } }
        }
    }

    @Test fun nativeCourseFieldsContinueThroughBothViewportEdgesWithoutAHardCut() {
        val course = StoredCourse(semester = "202601", week = 5, dayOfWeek = 5,
            periodStart = 1, periodEnd = 4, periods = setOf(1, 2, 3, 4), name = "数据库课程设计",
            teacher = "李敬民", location = "北主楼401", date = "2026-10-17", assessmentMethod = "考试")
        listOf("dark", "light").forEach { mode ->
            lateinit var scroll: ScrollView
            lateinit var column: DialogFrostedColumn
            lateinit var fields: List<EditText>
            main {
                AppCore.prefs.themeMode = mode
                AppCore.prefs.appFontPercent = PrefsRepository.MAX_FONT_PERCENT
                activity.applyThemeInPlace(mode == "dark")
                val detail = CourseEditDialog.create(activity, course.semester, course) {}
                descendants(detail.window!!.decorView).filterIsInstance<TextView>().single { it.text == "编辑" }.performClick()
                dialog = dialogs().last()
                val views = descendants(dialog!!.window!!.decorView)
                scroll = views.filterIsInstance<ScrollView>().single()
                column = views.filterIsInstance<DialogFrostedColumn>().single()
                fields = views.filterIsInstance<EditText>()
                column.isFocusableInTouchMode = true
                column.requestFocus()
            }
            awaitSettled {
                val surface = column.parent as View
                surface.alpha == 1f && surface.scaleX == 1f && surface.scaleY == 1f &&
                    surface.translationX == 0f && surface.translationY == 0f
            }
            listOf(true, false).forEach { topEdge ->
                val field = if (topEdge) fields.first() else fields.last()
                val paintProbe = android.graphics.drawable.ColorDrawable(0xb0be245a.toInt())
                val fieldBounds = Rect()
                val columnPosition = IntArray(2)
                var edge = 0
                var sampleX = 0
                main {
                    fieldBounds.set(0, 0, field.width, field.height)
                    (scroll.getChildAt(0) as ViewGroup).offsetDescendantRectToMyCoords(field, fieldBounds)
                    val desired = scroll.getChildAt(0).top + fieldBounds.centerY() - if (topEdge) 0 else scroll.height
                    scroll.scrollTo(0, desired)
                    assertEquals("把真实输入框中心移到视口边缘", desired, scroll.scrollY)
                    column.getLocationOnScreen(columnPosition)
                    edge = columnPosition[1] + if (topEdge) scroll.top else scroll.bottom
                    sampleX = columnPosition[0] + scroll.left + scroll.getChildAt(0).left +
                        fieldBounds.left + (fieldBounds.width() * .72f).toInt()
                    paintProbe.setBounds((field.width * .54f).toInt(), 0, (field.width * .90f).toInt(), field.height)
                    field.overlay.add(paintProbe)
                }
                Thread.sleep(1600)
                main {
                    assertEquals("截图前滚动位置仍应在输入框中心", scroll.getChildAt(0).top + fieldBounds.centerY() -
                        if (topEdge) 0 else scroll.height, scroll.scrollY)
                }
                val visible = screenshot()
                val edgeName = if (topEdge) "top" else "bottom"
                main { field.overlay.remove(paintProbe) }
                Thread.sleep(1600)
                val hidden = screenshot()
                // 同一真实输入框只切换定位色，排除浅色玻璃与背景近似时的自然低对比。
                fun difference(fromDp: Int, toDp: Int) = (Glass.dp(activity, fromDp)..Glass.dp(activity, toDp)).flatMap { dy ->
                    (-Glass.dp(activity, 8)..Glass.dp(activity, 8)).map { dx ->
                        val y = edge + if (topEdge) -dy else dy
                        val a = visible.getPixel(sampleX + dx, y)
                        val b = hidden.getPixel(sampleX + dx, y)
                        abs(Color.red(a) - Color.red(b)) + abs(Color.green(a) - Color.green(b)) + abs(Color.blue(a) - Color.blue(b))
                    }
                }.average()
                val inside = difference(1, 5)
                val fading = difference(7, 11)
                val outside = difference(17, 21)
                assertTrue("$mode/$edgeName 输入框应跨过视口，在外侧半透明渐退: $inside / $fading / $outside",
                    inside > fading + 2 && fading > outside + 6 && outside < 3)
                visible.recycle(); hidden.recycle()
            }
            main { dialogs().forEach { it.dismiss() } }
        }
    }

    @Test fun calendarsMessagesAndActionOnlyDialogsKeepTheirRestingEdgesClear() {
        val examples: List<() -> Dialog> = listOf(
            { GlassDialog.show(activity, "选择日期", content = CalendarDatePicker(activity, LocalDate.of(2026, 10, 17)),
                positive = "确定", maxHeightRatio = .92f) },
            { GlassDialog.show(activity, "确认删除课程？", message = "删除后将从课表中移除这节课。", positive = "确认删除") },
            { GlassDialog.show(activity, "检查更新", positive = "确定") }
        )
        examples.forEach { show ->
            main { dialog = show() }
            Thread.sleep(350)
            lateinit var column: DialogFrostedColumn
            val position = IntArray(2)
            main {
                column = descendants(dialog!!.window!!.decorView).filterIsInstance<DialogFrostedColumn>().single()
                // 用对比底色检查首尾没有被常驻的渐变层变色。
                column.setBackgroundColor(Color.MAGENTA)
                column.getLocationOnScreen(position)
            }
            Thread.sleep(400)
            val bitmap = screenshot()
            main {
                val top = bitmap.getPixel(position[0] + column.width / 2, position[1] + Glass.dp(context, 5))
                val bottom = bitmap.getPixel(position[0] + column.width / 2, position[1] + column.height - Glass.dp(context, 5))
                fun differs(color: Int) = abs(Color.red(color) - 255) + Color.green(color) + abs(Color.blue(color) - 255) > 30
                assertFalse("归位后顶部应清晰", differs(top))
                assertFalse("归位后底部应清晰", differs(bottom))
                descendants(dialog!!.window!!.decorView).filterIsInstance<ScrollView>().forEach {
                    assertEquals(View.OVER_SCROLL_ALWAYS, it.overScrollMode)
                }
                bitmap.recycle()
                dialog!!.dismiss()
            }
        }
    }

    @Test fun shortContentStaysClearAtTheBottomWithoutAddingAnArtificialScrollRange() {
        for (fixed in listOf(false, true)) {
            lateinit var marker: View
            lateinit var scroll: ScrollView
            main {
                marker = View(activity).apply { setBackgroundColor(Color.MAGENTA) }
                val content = android.widget.LinearLayout(activity).apply {
                    orientation = android.widget.LinearLayout.VERTICAL
                    addView(marker, android.widget.LinearLayout.LayoutParams(-1, Glass.dp(activity, 48)))
                }
                dialog = GlassDialog.show(activity, "短内容底部", content = content, positive = "确定",
                    maxHeightRatio = .32f, fixedHeight = fixed)
                scroll = descendants(dialog!!.window!!.decorView).filterIsInstance<ScrollView>().single()
            }
            fun await(condition: () -> Boolean) {
                val until = SystemClock.uptimeMillis() + 5_000
                while (SystemClock.uptimeMillis() < until) {
                    var ready = false
                    main { ready = condition() }
                    if (ready) return
                    Thread.sleep(30)
                }
                fail("等待短内容布局完成超时")
            }
            fun checkBottom(name: String) {
                Thread.sleep(350)
                val position = IntArray(2)
                var x = 0
                var y = 0
                main {
                    assertFalse("短内容不应被额外留白挤成可滚动", scroll.canScrollVertically(1) || scroll.canScrollVertically(-1))
                    marker.getLocationOnScreen(position)
                    x = position[0] + marker.width / 2
                    y = position[1] + marker.height - Glass.dp(activity, 2)
                }
                val bitmap = screenshot()
                try {
                    val actual = bitmap.getPixel(x, y)
                    val difference = abs(Color.red(actual) - 255) + Color.green(actual) + abs(Color.blue(actual) - 255)
                    assertTrue("最后一项底部应保持清晰原色: $actual", difference <= 3)
                    File(context.getExternalFilesDir(null), "dialog-short-bottom-$fixed-$name.png").outputStream().use {
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                } finally { bitmap.recycle() }
            }
            await { marker.height > 0 && !scroll.canScrollVertically(1) }
            checkBottom("initial")
            main { marker.layoutParams = marker.layoutParams.apply { height = Glass.dp(activity, 2000) } }
            await { scroll.canScrollVertically(1) }
            main {
                scroll.scrollTo(0, scroll.getChildAt(0).height)
                // 构造刚好放得下原有短内容的边界，验证不会多出只用于滚动留白的距离。
                marker.layoutParams = marker.layoutParams.apply {
                    height = scroll.height - scroll.paddingTop - scroll.paddingBottom
                }
            }
            await { !scroll.canScrollVertically(1) && !scroll.canScrollVertically(-1) }
            checkBottom("height-limit")
            main { dialog!!.dismiss() }
        }
    }

    @Test fun naturalBodyUsesTheAvailablePanelHeightWithoutAnExtraScreenRatioLimit() {
        lateinit var scroll: ScrollView
        main {
            val height = (activity.resources.displayMetrics.heightPixels * .48f).toInt()
            val content = View(activity).apply { minimumHeight = height }
            dialog = GlassDialog.show(activity, "固定信息", content = content, positive = "关闭", negative = null,
                maxHeightRatio = .8f)
            scroll = descendants(dialog!!.window!!.decorView).filterIsInstance<ScrollView>().single()
        }
        Thread.sleep(400)
        main {
            assertFalse("放得下的内容不应受原46%正文高度限制", scroll.canScrollVertically(1))
            assertEquals(View.OVER_SCROLL_ALWAYS, scroll.overScrollMode)
            dialog!!.dismiss()
        }
    }

    @Test fun shortDialogsBalanceBodyGapsAndCenterShortResultsInsideFixedHeight() {
        for ((mode, font) in listOf("light" to 100, "dark" to PrefsRepository.MAX_FONT_PERCENT)) {
            for (kind in listOf("static", "natural", "fixed")) {
                lateinit var marker: View
                main {
                    AppCore.prefs.themeMode = mode
                    AppCore.prefs.appFontPercent = font
                    activity.applyThemeInPlace(mode == "dark")
                    marker = object : View(activity) {
                        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec),
                                resolveSize(Glass.dp(activity, 48), heightMeasureSpec))
                        }
                    }
                    dialog = GlassDialog.show(activity, "均衡布局", content = marker, positive = "确定",
                        fixedHeight = kind == "fixed", maxHeightRatio = .4f)
                }
                Thread.sleep(400)
                main {
                    val views = descendants(dialog!!.window!!.decorView)
                    val title = views.filterIsInstance<TextView>().single { it.text == "均衡布局" }
                    val button = views.filterIsInstance<TextView>().single { it.text == "确定" }
                    val panel = views.filterIsInstance<DialogFrostedColumn>().single()
                    assertTrue("面板宽度完整", panel.width >= Glass.dp(activity, 248))
                    val titlePosition = IntArray(2).also(title::getLocationOnScreen)
                    val bodyPosition = IntArray(2).also(marker::getLocationOnScreen)
                    val buttonPosition = IntArray(2).also(button::getLocationOnScreen)
                    val before = bodyPosition[1] - titlePosition[1] - title.height
                    val after = buttonPosition[1] - bodyPosition[1] - marker.height
                    val bar = (button.parent as View).parent as View
                    assertTrue("$mode/$font/$kind 正文前后留白应均衡: $before / $after, " +
                        "bar=${bar.height}/${bar.paddingTop}/${bar.paddingBottom}, button=${button.top}/${button.height}",
                        abs(before - after) <= Glass.dp(activity, 1))
                    views.filterIsInstance<ScrollView>().forEach {
                        assertFalse("短内容无需人为滚动", it.canScrollVertically(1) || it.canScrollVertically(-1))
                    }
                }
                val bitmap = screenshot()
                File(context.getExternalFilesDir(null), "dialog-balanced-$mode-$font-$kind.png").outputStream().use {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                bitmap.recycle()
                main { dialog!!.dismiss() }
            }
        }
    }

    @Test fun expandableFormsKeepNativeScrollingAndTheirViewportWhenErrorsAppear() {
        for ((mode, font) in listOf("light" to 100, "dark" to PrefsRepository.MAX_FONT_PERCENT)) {
            val examples: List<() -> Dialog> = listOf(
                { AgendaEditDialog.show(activity, LocalDate.of(2026, 10, 17)) {} },
                { CourseEditDialog.create(activity, "202601", null, presetDay = 1, presetPeriod = 1) {} }
            )
            for ((index, show) in examples.withIndex()) {
                lateinit var scroll: ScrollView
                lateinit var column: DialogFrostedColumn
                main {
                    AppCore.prefs.themeMode = mode
                    AppCore.prefs.appFontPercent = font
                    activity.applyThemeInPlace(mode == "dark")
                    dialog = show()
                    val views = descendants(dialog!!.window!!.decorView)
                    scroll = views.filterIsInstance<ScrollView>().single()
                    column = views.filterIsInstance<DialogFrostedColumn>().single()
                }
                Thread.sleep(400)
                var initialHeight = 0
                var bodyHeight = 0
                main {
                    assertEquals("初始位于顶部", 0, scroll.scrollY)
                    assertEquals("$mode/$font/$index 始终允许边缘回弹", View.OVER_SCROLL_ALWAYS, scroll.overScrollMode)
                    initialHeight = column.height
                    bodyHeight = scroll.height
                    descendants(dialog!!.window!!.decorView).filterIsInstance<TextView>().single { it.text == "保存" }.performClick()
                }
                Thread.sleep(450)
                main {
                    assertEquals("出现错误后面板不跳高", initialHeight, column.height)
                    assertEquals("出现错误后正文视口不改变", bodyHeight, scroll.height)
                    scroll.scrollTo(0, scroll.getChildAt(0).height)
                    assertTrue("滚动位置由实际内容决定", scroll.scrollY >= 0)
                    assertFalse("已到最底", scroll.canScrollVertically(1))
                }
                main { dialog!!.dismiss() }
            }
        }
    }

    @Test fun calendarUsesActualWeeksWithoutChangingPanelHeightBetweenMonths() {
        lateinit var picker: CalendarDatePicker
        main {
            picker = CalendarDatePicker(activity, LocalDate.of(2021, 2, 1))
            dialog = GlassDialog.show(activity, "选择日期", content = picker, positive = "确定",
                maxHeightRatio = .92f)
        }
        Thread.sleep(450)
        var originalHeight = 0
        main { originalHeight = picker.height }
        for ((index, count) in listOf(4, 5, 5, 6).withIndex()) {
            if (index > 0) main { descendants(picker).single { it.contentDescription == "下个月" }.performClick() }
            Thread.sleep(120)
            main {
                val rows = descendants(picker).filterIsInstance<TextView>()
                    .filter { it.contentDescription?.toString()?.matches(Regex("2021年\\d+月\\d+日")) == true }
                    .onEach { if ((it.parent as View).visibility == View.VISIBLE) {
                        assertTrue("日期字号保持可读: ${it.textSize}, cell=${it.width}x${it.height}, " +
                            "month=$index picker=${picker.width}x${picker.height}",
                            it.textSize >= 12f * activity.resources.displayMetrics.scaledDensity)
                        assertTrue("日期数字应完整显示: ${it.text} / ${it.width}",
                            it.paint.measureText(it.text.toString()) <= it.width - it.compoundPaddingLeft - it.compoundPaddingRight)
                    } }
                    .map { it.parent as View }.distinct().filter { it.visibility == View.VISIBLE }
                assertEquals("仅显示当月实际周数", count, rows.size)
                assertEquals("月份切换不改变月历高度", originalHeight, picker.height)
                assertTrue("周行均匀分配空间", rows.maxOf { it.height } - rows.minOf { it.height } <= 5)
            }
        }
        val bitmap = screenshot()
        File(context.getExternalFilesDir(null), "dialog-calendar-balanced.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }

    @Test fun calendarHeadingAndDatesSlideTogetherAndRapidNavigationKeepsTheLatestMonth() {
        org.junit.Assume.assumeTrue(android.animation.ValueAnimator.areAnimatorsEnabled())
        val initial = LocalDate.of(2026, 12, 15)
        lateinit var picker: CalendarDatePicker
        main {
            picker = CalendarDatePicker(activity, initial)
            dialog = GlassDialog.show(activity, "选择日期", content = picker, positive = "确定")
        }
        Thread.sleep(500)
        fun press(label: String) = descendants(picker).single { it.contentDescription == label }.performClick()
        fun heading(month: String) = descendants(picker).filterIsInstance<TextView>().single { it.text == month }
        fun rows(firstDay: String) = descendants(picker).single { it.contentDescription == firstDay }
            .parent.parent as View

        main {
            press("下个月")
            assertTrue(heading("2027年1月").translationX > 0f)
            assertTrue(rows("2027年1月1日").translationX > 0f)
            press("上一年")
            assertTrue(heading("2026年1月").translationX < 0f)
            assertTrue(rows("2026年1月1日").translationX < 0f)
            press("下个月")
        }
        val deadline = SystemClock.uptimeMillis() + 3_000L
        var settled = false
        while (!settled && SystemClock.uptimeMillis() < deadline) {
            Thread.sleep(25)
            main { settled = rows("2026年2月1日").alpha == 1f }
        }
        main {
            assertTrue(settled)
            assertEquals(0f, heading("2026年2月").translationX, 0f)
            assertEquals(0f, rows("2026年2月1日").translationX, 0f)
            assertEquals(initial, picker.selectedDate)
            press("2026年2月28日")
            assertEquals(LocalDate.of(2026, 2, 28), picker.selectedDate)
        }
    }

    @Test fun calendarHorizontalSwipesTurnOneMonthWithoutPickingTheDayUnderTheFinger() {
        val initial = LocalDate.of(2026, 12, 15)
        lateinit var picker: CalendarDatePicker
        main {
            picker = CalendarDatePicker(activity, initial)
            dialog = GlassDialog.show(activity, "选择日期", content = picker, positive = "确定")
        }
        Thread.sleep(450)
        fun swipe(from: String, delta: Int) {
            val position = IntArray(2)
            var x = 0f
            var y = 0f
            main {
                val cell = descendants(picker).single { it.contentDescription == from }
                cell.getLocationOnScreen(position)
                x = position[0] + cell.width / 2f
                y = position[1] + cell.height / 2f
            }
            val start = SystemClock.uptimeMillis()
            val move = delta * activity.resources.displayMetrics.density
            listOf(MotionEvent.ACTION_DOWN to 0f, MotionEvent.ACTION_MOVE to move * .45f,
                MotionEvent.ACTION_MOVE to move, MotionEvent.ACTION_UP to move).forEach { (action, dx) ->
                val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x + dx, y, 0)
                instrumentation.sendPointerSync(event)
                event.recycle()
            }
            Thread.sleep(260)
        }
        swipe("2026年12月18日", -85)
        main {
            assertTrue(descendants(picker).any { it.contentDescription == "2027年1月15日" })
            assertEquals(initial, picker.selectedDate)
        }
        swipe("2027年1月12日", 85)
        main {
            assertTrue(descendants(picker).any { it.contentDescription == "2026年12月15日" && it.isSelected })
            assertEquals(initial, picker.selectedDate)
        }
    }

    @Test fun calendarSelectionMovesTheMarkerAndTransitionsTheCaptionThroughRapidPicks() {
        org.junit.Assume.assumeTrue(android.animation.ValueAnimator.areAnimatorsEnabled())
        lateinit var picker: CalendarDatePicker
        main {
            picker = CalendarDatePicker(activity, LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 13))
            dialog = GlassDialog.show(activity, "选择日期", content = picker, positive = "确定")
        }
        awaitSettled { picker.isLaidOut && picker.hasWindowFocus() }
        fun cell(day: Int) = descendants(picker).single { it.contentDescription == "2026年12月${day}日" }
        val grid = (cell(7).parent as View).parent as View
        val progress = grid.javaClass.getDeclaredField("selectionProgress").apply { isAccessible = true }
        val spot = grid.javaClass.getDeclaredMethod("marker").apply { isAccessible = true }
        fun markerX(): Float {
            val marker = spot.invoke(grid)!!
            return marker.javaClass.getDeclaredField("x").apply { isAccessible = true }.getFloat(marker)
        }
        val caption = descendants(picker).filterIsInstance<cn.wyu.timetable.ui.academic.DataValueText>().single()
        var start = 0f
        var target = 0f
        main {
            start = markerX()
            val targetCell = cell(9)
            target = (targetCell.parent as View).left + targetCell.left + targetCell.width / 2f
            targetCell.performClick()
            assertTrue(targetCell.isSelected)
            assertEquals(start, markerX(), 1f)
        }
        awaitSettled {
            progress.getFloat(grid) in .02f.. .98f && caption.isTransitioning && markerX() > start && markerX() < target
        }
        main {
            cell(11).performClick()
            descendants(picker).single { it.contentDescription == "选择今天" }.performClick()
            assertTrue(cell(13).isSelected)
            assertEquals(LocalDate.of(2026, 12, 13), picker.selectedDate)
        }
        awaitSettled { progress.getFloat(grid) == 1f && !caption.isTransitioning }
        main {
            val today = cell(13)
            assertEquals((today.parent as View).left + today.left + today.width / 2f, markerX(), .1f)
            assertEquals("12月13日 周日", caption.text.toString())
        }
    }

    @Test fun longMessageOnlyDialogsKeepTheirActionsVisibleAndCanScroll() {
        var accepted = false
        main {
            dialog = GlassDialog.show(activity, "课表安排有变化", message = (1..60).joinToString("\n") { "第 $it 项课程安排" },
                positive = "知道了", onPositive = { accepted = true })
        }
        Thread.sleep(350)
        main {
            val views = descendants(dialog!!.window!!.decorView)
            val scroll = views.filterIsInstance<ScrollView>().single()
            val action = views.filterIsInstance<TextView>().single { it.text == "知道了" }
            assertTrue(scroll.getChildAt(0).height > scroll.height)
            scroll.scrollTo(0, scroll.getChildAt(0).height)
            assertTrue(scroll.scrollY > 0)
            assertTrue(action.isShown)
            assertTrue(action.performClick())
            assertTrue(accepted)
        }
    }

    @Test fun currentCourseEditorAndOtherModalEntryPointsUseTheSameChrome() {
        val course = StoredCourse(semester = "202601", week = 5, dayOfWeek = 5,
            periodStart = 3, periodEnd = 4, periods = setOf(3, 4), name = "MySQL数据库设计与应用",
            teacher = "王柱", location = "北主楼401", date = "2026-10-16", courseType = "专业选修课",
            courseSequence = "001", assessmentMethod = "考查")
        fun capture(name: String, show: () -> Unit) {
            main { show(); dialog = dialogs().last() }
            Thread.sleep(400)
            main {
                val views = descendants(dialog!!.window!!.decorView)
                assertEquals(1, views.filterIsInstance<DialogFrostedColumn>().size)
                val actions = views.filterIsInstance<TextView>().filter { it.isClickable && it.parent is GlassActionFrame }
                assertTrue(actions.isNotEmpty())
            }
            val bitmap = screenshot()
            File(context.getExternalFilesDir(null), "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
        fun close() = main { dialogs().forEach { it.dismiss() } }
        capture("current-course-detail-frost") { CourseEditDialog.create(activity, course.semester, course) {} }
        main {
            val views = descendants(dialog!!.window!!.decorView)
            assertTrue(views.none { it is android.widget.EditText })
            assertNotNull(views.filterIsInstance<TextView>().firstOrNull { it.text == "课程名称" })
        }
        capture("current-course-editor-frost") {
            descendants(dialog!!.window!!.decorView).filterIsInstance<TextView>().single { it.text == "编辑" }.performClick()
        }
        main {
            val views = descendants(dialog!!.window!!.decorView)
            assertNotNull(views.filterIsInstance<TextView>().firstOrNull { it.text == "编辑课程" })
            assertTrue(views.filterIsInstance<TextView>().none { it.text == "星期" })
        }
        capture("current-calendar-frost") {
            descendants(dialog!!.window!!.decorView).single { it.contentDescription == "选择日期" }.performClick()
        }
        close()
        capture("current-agenda-frost") { AgendaEditDialog.show(activity, LocalDate.of(2026, 10, 17)) {} }
        capture("current-tags-frost") {
            descendants(dialog!!.window!!.decorView).filterIsInstance<AgendaTagChip>().first().performClick()
        }
        close()
        capture("current-update-frost") {
            UpdatePrompt.show(activity, ReleaseUpdates.Update("2.10.2", (1..16).joinToString("\n") { "优化课程、日程和弹窗中的显示与交互。" },
                0L, 0L, "", null)) {}
        }
        close()
        capture("current-week-frost") { GlassDialog.showList(activity, "选择周次", (1..20).map { "第 $it 周" }) {} }
        close()
        capture("current-confirm-frost") { GlassDialog.show(activity, "确认删除课程？", message = "删除后将从课表中移除这节课。", positive = "确认删除") }
        close()
    }

    private fun dialogs(): List<Dialog> {
        @Suppress("UNCHECKED_CAST") val refs = GlassDialog::class.java.getDeclaredField("openDialogs")
            .apply { isAccessible = true }.get(GlassDialog) as List<WeakReference<Dialog>>
        return refs.mapNotNull { it.get()?.takeIf(Dialog::isShowing) }
    }

    @Test fun bothEdgesBecomeProgressivelyBlurredAndFollowScrollingWhileActionsStayClearAndClickable() {
        lateinit var column: DialogFrostedColumn
        lateinit var scroll: ScrollView
        lateinit var confirm: TextView
        var clicked = false
        main {
            val pattern = object : View(activity) {
                private val paint = Paint()
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), Glass.dp(context, 1600))
                }
                override fun onDraw(canvas: Canvas) {
                    val bar = Glass.dp(context, 24)
                    val band = Glass.dp(context, 80)
                    for (row in 0..height / band) for (col in 0..width / bar) {
                        paint.color = if ((col + row) % 2 == 0) Color.WHITE else Color.BLACK
                        canvas.drawRect((col * bar).toFloat(), (row * band).toFloat(),
                            ((col + 1) * bar).toFloat(), ((row + 1) * band).toFloat(), paint)
                    }
                }
            }
            dialog = GlassDialog.show(activity, "渐变遮罩", content = pattern, positive = "确定", onPositive = { clicked = true })
            val views = descendants(dialog!!.window!!.decorView)
            column = views.filterIsInstance<DialogFrostedColumn>().single()
            scroll = views.filterIsInstance<ScrollView>().single()
            confirm = views.filterIsInstance<TextView>().single { it.text == "确定" }
        }
        Thread.sleep(500)
        main {
            // 避开棋盘格横向换色的接缝，否则垂直模糊会抵消横向条纹，
            // 遮罩高度变化后原先固定的滚动位置恰好可能落在接缝上。
            val band = Glass.dp(context, 80)
            val initial = Glass.dp(context, 300)
            val origin = scroll.top + scroll.paddingTop
            val samples = listOf(Glass.dp(context, 8), scroll.top - Glass.dp(context, 2),
                scroll.top + Glass.dp(context, 2), column.height - Glass.dp(context, 8),
                scroll.bottom + Glass.dp(context, 2), column.height - scroll.top - Glass.dp(context, 2))
            val offset = (0 until band).maxBy { candidate ->
                samples.minOf { sample ->
                    val phase = Math.floorMod(initial + candidate + sample - origin, band)
                    minOf(phase, band - phase)
                }
            }
            scroll.scrollTo(0, initial + offset)
        }
        Thread.sleep(350)
        val bitmap = screenshot()
        val position = IntArray(2)
        var top = 0
        var bottom = 0
        var width = 0
        main {
            column.getLocationOnScreen(position)
            top = scroll.top; bottom = scroll.bottom; width = column.width
        }
        File(context.getExternalFilesDir(null), "dialog-frost-stripes.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        val nearTop = position[1] + top + Glass.dp(context, 14)
        val farTop = position[1] + top - Glass.dp(context, 2)
        val nearBottom = position[1] + bottom - Glass.dp(context, 14)
        val farBottom = position[1] + bottom + Glass.dp(context, 2)
        fun softness(y: Int, left: Float, right: Float): Float {
            val pixels = (position[0] + (width * left).toInt() until position[0] + (width * right).toInt())
                .map { Color.red(bitmap.getPixel(it, y)) }
            val low = pixels.min(); val high = pixels.max()
            assertTrue("条纹应透过遮罩显示: y=$y, contrast=${high - low}", high - low > 12)
            return pixels.count { it > low + (high - low) * .15f && it < high - (high - low) * .15f }.toFloat() / pixels.size
        }
        val topNear = softness(nearTop, .57f, .9f)
        val topFar = softness(farTop, .57f, .9f)
        val bottomNear = softness(nearBottom, .1f, .38f)
        val bottomFar = softness(farBottom, .1f, .38f)
        assertTrue("顶部远处应比靠近正文处更模糊: $topNear → $topFar", topFar > topNear + .2f)
        assertTrue("底部远处应比靠近正文处更模糊: $bottomNear → $bottomFar", bottomFar > bottomNear + .2f)
        val clear = softness(position[1] + top + Glass.dp(context, 32), .57f, .9f)
        val clearBottom = softness(position[1] + bottom - Glass.dp(context, 32), .1f, .38f)
        assertTrue("上下过渡以外正文应清晰: $clear / $clearBottom", clear < .1f && clearBottom < .1f)
        // 靠近视口边界时已经模糊，更靠内的区域保持清晰。
        val innerTop = softness(position[1] + top + Glass.dp(context, 2), .57f, .9f)
        // 上下使用距各自视口边界相同的位置取样。
        val innerBottom = softness(position[1] + bottom - Glass.dp(context, 2), .1f, .38f)
        assertTrue("顶部模糊应在正文内开始，避免视口处硬截断: $innerTop", innerTop > clear + .08f)
        assertTrue("底部应与顶部使用等高的渐进模糊: $innerBottom", innerBottom > clear + .08f)
        var oldScroll = 0
        main { oldScroll = scroll.scrollY; scroll.scrollBy(0, Glass.dp(context, 80)) }
        main { assertEquals("正文已滚动一行条纹", Glass.dp(context, 80), scroll.scrollY - oldScroll) }
        var difference = 0.0
        var moved: Bitmap? = null
        // UI 滚动和 GPU 合成分别完成；等待实际合成帧，而不是依赖一次固定延时。
        for (attempt in 0..7) {
            Thread.sleep(200)
            moved?.recycle()
            moved = screenshot()
            difference = (position[0] + (width * .57f).toInt() until position[0] + (width * .9f).toInt())
                .map { abs(Color.red(bitmap.getPixel(it, nearTop)) - Color.red(moved!!.getPixel(it, nearTop))) }.average()
            if (difference > 25) break
        }
        File(context.getExternalFilesDir(null), "dialog-frost-moved.png").outputStream().use {
            moved!!.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        assertTrue("遮罩内的内容要随正文滚动: $difference", difference > 25)
        bitmap.recycle(); moved!!.recycle()
        main {
            val surface = confirm.parent as GlassActionFrame
            val row = surface.parent as ViewGroup
            assertEquals(Glass.dp(context, 10), surface.top)
            assertEquals(Glass.dp(context, 10), row.height - surface.bottom)
            assertEquals(1f, confirm.alpha, 0f)
            assertTrue(confirm.performClick())
            assertTrue(clicked)
        }
    }

    @Test fun scrollingFramesKeepFrostedEdgesInPhaseWithTheBody() {
        lateinit var scroll: AppScrollView
        lateinit var column: DialogFrostedColumn
        lateinit var pattern: View
        var stepping = false
        var phase = false
        main {
            AppCore.prefs.themeMode = "light"
            activity.applyThemeInPlace(false)
            pattern = object : View(activity) {
                    private val paint = Paint()
                    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), Glass.dp(context, 1200))
                    }
                    override fun onDraw(canvas: Canvas) {
                        paint.color = if (phase) Color.rgb(240, 30, 30) else Color.rgb(30, 30, 240)
                        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
                    }
            }
            dialog = GlassDialog.show(activity, "滚动同步", content = pattern, positive = "确定")
            column = descendants(dialog!!.window!!.decorView).filterIsInstance<DialogFrostedColumn>().single()
            scroll = descendants(dialog!!.window!!.decorView).filterIsInstance<AppScrollView>().single()
        }
        Thread.sleep(500)
        val position = IntArray(2)
        var x = 0
        var top = 0
        var bottom = 0
        val driver = android.view.ViewTreeObserver.OnPreDrawListener {
            if (stepping) {
                phase = !phase
                scroll.scrollTo(0, Glass.dp(context, if (phase) 120 else 200))
                pattern.invalidate()
                scroll.postInvalidateOnAnimation()
            }
            true
        }
        main {
            scroll.viewTreeObserver.addOnPreDrawListener(driver)
            column.getLocationOnScreen(position)
            x = position[0] + column.width / 2
            top = position[1] + scroll.top
            bottom = position[1] + scroll.bottom
            stepping = true
            scroll.invalidate()
        }
        try {
            repeat(10) { frame ->
                Thread.sleep(70)
                val image = screenshot()
                try {
                    // 从实际视口两端内外取样，在不同窗口高度都覆盖到边缘模糊。
                    val body = image.getPixel(x, (top + bottom) / 2)
                    val bodyPhase = Color.red(body) - Color.blue(body)
                    for ((edge, inward) in listOf(top to 1, bottom to -1)) {
                        for (offset in listOf(-2, 2, 8, 14)) {
                            val color = image.getPixel(x, edge + inward * Glass.dp(activity, offset))
                            val edgePhase = Color.red(color) - Color.blue(color)
                            assertTrue("第 $frame 帧边缘 $inward/$offset dp 与正文应保持同色: $edgePhase / $bodyPhase",
                                edgePhase * bodyPhase > 0)
                        }
                    }
                } finally { image.recycle() }
            }
        } finally { main { stepping = false; scroll.viewTreeObserver.removeOnPreDrawListener(driver); scroll.invalidate() } }
    }

    @Test fun buttonSamplingDoesNotAdvanceTheWindowScrollBeforeItsFirstDraw() = main {
        val column = DialogFrostedColumn(activity).apply { orientation = android.widget.LinearLayout.VERTICAL }
        var scrollUpdates = 0
        val scroll = object : ScrollView(activity) {
            override fun computeScroll() { scrollUpdates++; super.computeScroll() }
        }
        scroll.addView(TextView(activity).apply { minHeight = Glass.dp(activity, 480) })
        column.addView(scroll, ViewGroup.LayoutParams(-1, Glass.dp(activity, 160)))
        column.follow(scroll)
        val action = TextView(activity)
        column.addView(action)
        column.measure(View.MeasureSpec.makeMeasureSpec(Glass.dp(activity, 300), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        column.layout(0, 0, column.measuredWidth, column.measuredHeight)
        val sample = RenderNode("DialogSamplingProbe")
        val before = scrollUpdates
        val recording = sample.beginRecording(column.width, column.height)
        try { column.drawSamplingUnderlay(recording, action) }
        finally { sample.endRecording(); sample.discardDisplayList() }
        assertEquals("按钮采样不能推进滚动状态", before, scrollUpdates)
    }

    @Test fun nativeCourseEditorHandlesPullingPastBothEndsAndReversing() {
        val course = StoredCourse(semester = "202601", week = 5, dayOfWeek = 5,
            periodStart = 1, periodEnd = 4, periods = setOf(1, 2, 3, 4), name = "数据库课程设计",
            teacher = "李敬民", location = "北主楼401", date = "2026-10-17", assessmentMethod = "考试")
        listOf("light", "dark").forEach { mode ->
            lateinit var scroll: ScrollView
            lateinit var save: TextView
            lateinit var panel: View
            main {
                AppCore.prefs.themeMode = mode
                AppCore.prefs.appFontPercent = PrefsRepository.MAX_FONT_PERCENT
                activity.applyThemeInPlace(mode == "dark")
                val detail = CourseEditDialog.create(activity, course.semester, course) {}
                descendants(detail.window!!.decorView).filterIsInstance<TextView>().single { it.text == "编辑" }.performClick()
                dialog = dialogs().last()
                val views = descendants(dialog!!.window!!.decorView)
                scroll = views.filterIsInstance<ScrollView>().single()
                save = views.filterIsInstance<TextView>().single { it.text == "保存" }
                val column = views.filterIsInstance<DialogFrostedColumn>().single()
                panel = column.parent as View
                column.isFocusableInTouchMode = true
                column.requestFocus()
                scroll.scrollTo(0, 0)
            }
            Thread.sleep(400)
            // 动作栏的像素坐标应在入场结束后取基准，不能把慢帧中的缩放误判成滚动位移。
            val settleDeadline = SystemClock.uptimeMillis() + 3000L
            var settled = false
            while (!settled && SystemClock.uptimeMillis() < settleDeadline) {
                main { settled = panel.alpha == 1f && panel.scaleX == 1f && panel.scaleY == 1f }
                if (!settled) Thread.sleep(20L)
            }
            assertTrue("等待面板入场完成", settled)
            val position = IntArray(2)
            val actionPosition = IntArray(2)
            var viewportHeight = 0
            main {
                scroll.getLocationOnScreen(position)
                save.getLocationOnScreen(actionPosition)
                for (caption in listOf("课程名称", "教师", "地点")) {
                    val label = descendants(dialog!!.window!!.decorView).filterIsInstance<TextView>().single { it.text == caption }
                    assertEquals("字段标题不能被辅助渲染节点挤窄: $caption", 1, label.lineCount)
                }
                viewportHeight = scroll.height
                assertTrue(scroll.canScrollVertically(1))
            }
            fun capture(stage: String) {
                Thread.sleep(120)
                val image = screenshot()
                File(context.getExternalFilesDir(null), "course-live-$mode-$stage.png").outputStream().use {
                    image.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                image.recycle()
                main {
                    val current = IntArray(2)
                    save.getLocationOnScreen(current)
                    assertArrayEquals("拖动正文时操作区不能跟着移动", actionPosition, current)
                    assertTrue(save.isShown)
                }
            }
            fun pull(top: Boolean) {
                val downTime = SystemClock.uptimeMillis()
                val x = position[0] + scroll.width * .5f
                fun touch(action: Int, fraction: Float) {
                    val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action,
                        x, position[1] + viewportHeight * fraction, 0)
                    event.source = InputDevice.SOURCE_TOUCHSCREEN
                    try { assertTrue(instrumentation.uiAutomation.injectInputEvent(event, true)) }
                    finally { event.recycle() }
                    Thread.sleep(16)
                }
                val edge = if (top) "top" else "bottom"
                touch(MotionEvent.ACTION_DOWN, if (top) .3f else .7f)
                try {
                    (1..8).forEach { step ->
                        touch(MotionEvent.ACTION_MOVE, if (top) .3f + .05f * step else .7f - .05f * step)
                    }
                    main {
                        assertFalse("拉到边界时不能越过滚动范围", scroll.canScrollVertically(if (top) -1 else 1))
                    }
                    capture("$edge-pull")
                    (1..12).forEach { step ->
                        touch(MotionEvent.ACTION_MOVE, if (top) .7f - .05f * step else .3f + .05f * step)
                    }
                    capture("$edge-reverse")
                    main {
                        assertTrue("反向拖动后正文应离开边界继续滚动", scroll.canScrollVertically(if (top) -1 else 1))
                    }
                } finally { touch(MotionEvent.ACTION_UP, if (top) .1f else .9f) }
                Thread.sleep(200)
            }
            pull(true)
            main { scroll.scrollTo(0, scroll.getChildAt(0).height) }
            Thread.sleep(200)
            pull(false)
            main { dialogs().forEach { it.dismiss() } }
        }
    }

    @Test fun pullingFromEitherEndKeepsLiveContentBeyondTheOppositeViewportEdge() {
        for ((mode, font) in listOf("dark" to 100, "light" to PrefsRepository.MAX_FONT_PERCENT)) {
            lateinit var scroll: ScrollView
            lateinit var column: DialogFrostedColumn
            var green = false
            lateinit var pattern: View
            main {
                AppCore.prefs.themeMode = mode
                AppCore.prefs.appFontPercent = font
                activity.applyThemeInPlace(mode == "dark")
                pattern = object : View(activity) {
                    private val paint = Paint()
                    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), Glass.dp(context, 1800))
                    }
                    override fun onDraw(canvas: Canvas) {
                        val stripe = Glass.dp(context, 24)
                        for (col in 0..width / stripe) {
                            paint.color = if (col % 2 == 0) {
                                if (green) Color.GREEN else Color.WHITE
                            } else Color.BLACK
                            canvas.drawRect((col * stripe).toFloat(), 0f,
                                ((col + 1) * stripe).toFloat(), height.toFloat(), paint)
                        }
                    }
                }
                dialog = GlassDialog.show(activity, "边界实时模糊", content = pattern, positive = "确定")
                val views = descendants(dialog!!.window!!.decorView)
                scroll = views.filterIsInstance<ScrollView>().single()
                column = views.filterIsInstance<DialogFrostedColumn>().single()
                column.setBackgroundColor(Color.rgb(70, 70, 70))
            }
            awaitSettled {
                val surface = column.parent as View
                scroll.height > 0 && surface.alpha == 1f && surface.scaleX == 1f && surface.scaleY == 1f &&
                    surface.translationX == 0f && surface.translationY == 0f
            }
            for (pullTop in listOf(true, false)) {
                val position = IntArray(2)
                val panel = IntArray(2)
                main {
                    green = false; pattern.invalidate()
                    scroll.scrollTo(0, if (pullTop) 0 else scroll.getChildAt(0).height)
                    scroll.getLocationOnScreen(position)
                    column.getLocationOnScreen(panel)
                }
                Thread.sleep(250)
                val down = SystemClock.uptimeMillis()
                fun touch(action: Int, fraction: Float) {
                    val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                        position[0] + scroll.width * .5f, position[1] + scroll.height * fraction, 0)
                        .apply { source = InputDevice.SOURCE_TOUCHSCREEN }
                    try { assertTrue(instrumentation.uiAutomation.injectInputEvent(event, true)) }
                    finally { event.recycle() }
                    Thread.sleep(20)
                }
                val edge = if (pullTop) "bottom" else "top"
                touch(MotionEvent.ACTION_DOWN, if (pullTop) .25f else .75f)
                try {
                    for (step in 1..10) touch(MotionEvent.ACTION_MOVE,
                        if (pullTop) .25f + step * .045f else .75f - step * .045f)
                    Thread.sleep(200)
                    val before = screenshot()
                    main { green = true; pattern.invalidate() }
                    Thread.sleep(200)
                    val after = screenshot()
                    try {
                        var boundary = 0
                        main {
                            column.getLocationOnScreen(panel)
                            boundary = panel[1] + if (pullTop) scroll.bottom else scroll.top
                        }
                        // 比较贴近视口外侧的像素，拉伸距离变动时外沿可以自然减弱。
                        val y = boundary + Glass.dp(context, 1) * if (pullTop) 1 else -1
                        val start = panel[0] + (column.width * if (pullTop) .1f else .65f).toInt()
                        val end = panel[0] + (column.width * if (pullTop) .33f else .88f).toInt()
                        val pixels = (start until end).map { before.getPixel(it, y) }
                        val contrast = pixels.maxOf { Color.red(it) } - pixels.minOf { Color.red(it) }
                        val liveChange = (start until end).map { x ->
                            Color.red(before.getPixel(x, y)) - Color.red(after.getPixel(x, y))
                        }.average()
                        for ((state, bitmap) in listOf("before" to before, "after" to after)) {
                            File(context.getExternalFilesDir(null), "dialog-pull-live-$mode-$edge-$state.png").outputStream().use {
                                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                            }
                        }
                        assertTrue("$mode/$edge 拉伸时视口外仍应透出条纹: $contrast", contrast > 20)
                        assertTrue("$mode/$edge 持续按住时遮罩应实时更新正文: $liveChange", liveChange > 15)
                    } finally { before.recycle(); after.recycle() }
                } finally { touch(MotionEvent.ACTION_UP, if (pullTop) .7f else .3f) }
                Thread.sleep(250)
            }
            main { dialogs().forEach { it.dismiss() } }
        }
    }

    @Test fun markdownEndsStayClearAndScrollingStaysBelowTheHeaderInBothThemes() {
        for ((mode, font) in listOf("dark" to 100, "light" to PrefsRepository.MAX_FONT_PERCENT)) {
            lateinit var scroll: ScrollView
            lateinit var column: DialogFrostedColumn
            lateinit var markdown: TextView
            main {
                AppCore.prefs.themeMode = mode; AppCore.prefs.appFontPercent = font
                activity.applyThemeInPlace(mode == "dark")
                markdown = ReleaseMarkdown.create(activity, (1..18).joinToString("\n") { "- 第 $it 项更新说明，检查正文完整可读。" } +
                    "\n\n相关 PR：[查看详情](https://github.com/codeBennyLaw/WyuTimetable/pull/65)")
                dialog = GlassDialog.show(activity, "详细更新日志", message = "发布时间：2026-11-19 08:18:48",
                    content = markdown, negative = null, fixedHeight = true, maxHeightRatio = .248f)
                val views = descendants(dialog!!.window!!.decorView)
                scroll = views.filterIsInstance<ScrollView>().single()
                column = views.filterIsInstance<DialogFrostedColumn>().single()
            }
            awaitSettled { scroll.height > 0 && (column.parent as View).scaleX == 1f && scroll.canScrollVertically(1) }
            var originalHeight = 0
            main {
                originalHeight = column.height
                assertEquals("打开时显示正文开头", 0, scroll.scrollY)
                scroll.scrollTo(0, scroll.getChildAt(0).height)
            }
            Thread.sleep(180)
            main {
                assertFalse("已经滑到底", scroll.canScrollVertically(1))
                val contentPosition = IntArray(2).also(markdown::getLocationOnScreen)
                val viewportPosition = IntArray(2).also(scroll::getLocationOnScreen)
                val lastLine = contentPosition[1] + markdown.totalPaddingTop + markdown.layout.getLineBottom(markdown.lineCount - 1)
                assertTrue("相关 PR 末行完整留在可读视口", lastLine <= viewportPosition[1] + scroll.height - scroll.paddingBottom + 1)
                assertEquals("滚动不改变弹窗高度", originalHeight, column.height)
            }
            main { markdown.setBackgroundColor(Color.GREEN) }
            val probe = screenshot()
            val panelPosition = IntArray(2)
            val scrollPosition = IntArray(2)
            main { column.getLocationOnScreen(panelPosition); scroll.getLocationOnScreen(scrollPosition) }
            val leaked = (panelPosition[1] + Glass.dp(context, 18) until scrollPosition[1] - Glass.dp(context, 11)).sumOf { y ->
                (panelPosition[0] + Glass.dp(context, 20) until panelPosition[0] + column.width - Glass.dp(context, 20)).count { x ->
                    val color = probe.getPixel(x, y)
                    Color.green(color) > 200 && Color.red(color) < 30 && Color.blue(color) < 30
                }
            }
            probe.recycle()
            assertEquals("正文不能绘制到固定标题或发布时间区域", 0, leaked)
            main { markdown.background = null }
            val image = screenshot()
            File(context.getExternalFilesDir(null), "412-markdown-bottom-$mode-$font.png").outputStream().use {
                image.compress(Bitmap.CompressFormat.PNG, 100, it)
            }; image.recycle()
            main { dialog!!.dismiss() }
        }
    }

    @Test fun shortBodyRespondsToPullingInBothDirectionsAndReturnsWithoutMovingChrome() {
        lateinit var scroll: ScrollView
        lateinit var column: DialogFrostedColumn
        main {
            val stripes = object : View(activity) {
                val paint = Paint()
                override fun onMeasure(w: Int, h: Int) { setMeasuredDimension(MeasureSpec.getSize(w), Glass.dp(context, 140)) }
                override fun onDraw(canvas: Canvas) {
                    val band = Glass.dp(context, 12)
                    for (row in 0..height / band) {
                        paint.color = if (row % 2 == 0) Color.WHITE else Color.BLACK
                        canvas.drawRect(0f, (row * band).toFloat(), width.toFloat(), ((row + 1) * band).toFloat(), paint)
                    }
                }
            }
            dialog = GlassDialog.show(activity, "短正文回弹", content = stripes, positive = "确定")
            val views = descendants(dialog!!.window!!.decorView)
            scroll = views.filterIsInstance<ScrollView>().single()
            column = views.filterIsInstance<DialogFrostedColumn>().single()
        }
        awaitSettled { scroll.height > 0 && (column.parent as View).scaleX == 1f }
        val pos = IntArray(2)
        main {
            assertFalse(scroll.canScrollVertically(1) || scroll.canScrollVertically(-1))
            assertEquals(View.OVER_SCROLL_ALWAYS, scroll.overScrollMode)
            scroll.getLocationOnScreen(pos)
        }
        val baseline = screenshot()
        for (direction in listOf(1, -1)) {
            val time = SystemClock.uptimeMillis()
            fun touch(action: Int, fraction: Float) {
                val event = MotionEvent.obtain(time, SystemClock.uptimeMillis(), action,
                    pos[0] + scroll.width * .5f, pos[1] + scroll.height * fraction, 0)
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                try { assertTrue(instrumentation.uiAutomation.injectInputEvent(event, true)) } finally { event.recycle() }
                Thread.sleep(20)
            }
            val start = if (direction > 0) .25f else .75f
            touch(MotionEvent.ACTION_DOWN, start)
            try {
                for (step in 1..8) touch(MotionEvent.ACTION_MOVE, start + direction * .05f * step)
                val pulled = screenshot()
                val x = pos[0] + scroll.width / 2
                val changed = (pos[1] + scroll.paddingTop until pos[1] + scroll.height - scroll.paddingBottom)
                    .count { y -> abs(Color.red(baseline.getPixel(x, y)) - Color.red(pulled.getPixel(x, y))) > 40 }
                assertTrue("短内容上下拉动均有真实像素响应: $direction / $changed", changed > Glass.dp(context, 4))
                File(context.getExternalFilesDir(null), "412-short-pull-$direction.png").outputStream().use {
                    pulled.compress(Bitmap.CompressFormat.PNG, 100, it)
                }; pulled.recycle()
            } finally { touch(MotionEvent.ACTION_UP, start + direction * .4f) }
            Thread.sleep(650)
            main {
                assertEquals("松手归位不产生虚假滚动距离", 0, scroll.scrollY)
                val after = IntArray(2).also(scroll::getLocationOnScreen)
                assertArrayEquals("标题和正文布局不被拖动改变", pos, after)
            }
        }
        baseline.recycle()
    }

    @Test fun blurredOverflowFadesBeforeTheBottomGapWithoutTintingTheWholePanel() {
        lateinit var scroll: ScrollView
        lateinit var column: DialogFrostedColumn
        val base = Color.rgb(48, 56, 65)
        main {
            val stripe = object : View(activity) {
                private val paint = Paint().apply { color = Color.WHITE }
                override fun onMeasure(widthSpec: Int, heightSpec: Int) {
                    setMeasuredDimension(MeasureSpec.getSize(widthSpec), Glass.dp(activity, 1200))
                }
                override fun onDraw(canvas: Canvas) {
                    canvas.drawRect(width * .25f, 0f, width * .75f, height.toFloat(), paint)
                }
            }
            dialog = GlassDialog.show(activity, "更新日志", content = stripe, negative = null, fixedHeight = true)
            val views = descendants(dialog!!.window!!.decorView)
            column = views.filterIsInstance<DialogFrostedColumn>().single()
            scroll = views.filterIsInstance<ScrollView>().single()
            column.setBackgroundColor(base)
        }
        awaitSettled {
            val panel = column.parent as View
            scroll.canScrollVertically(1) && panel.alpha == 1f && panel.scaleX == 1f && panel.scaleY == 1f &&
                panel.translationX == 0f && panel.translationY == 0f
        }
        val pos = IntArray(2)
        main {
            scroll.scrollTo(0, Glass.dp(activity, 120))
            column.getLocationOnScreen(pos)
        }
        val bitmap = screenshot()
        main { column.getLocationOnScreen(pos) }
        try {
            File(context.getExternalFilesDir(null), "412-frost-edge-probe.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            fun redAt(x: Int, y: Int) = Color.red(bitmap.getPixel(pos[0] + x, pos[1] + y))
            for (edge in listOf(scroll.top to -1, scroll.bottom to 1)) {
                val (y, direction) = edge
                val center = column.width / 2
                val profile = listOf(-4, 0, 3, 6, 10, 17).map { offset ->
                    redAt(center, y + direction * Glass.dp(activity, offset))
                }
                assertTrue("实时正文在视口边缘仍可见", profile[1] > Color.red(base) + 30)
                assertTrue("模糊横跨视口边界并逐段淡出 $direction：$profile",
                    profile.zipWithNext().all { (inner, outer) -> inner > outer })
                assertEquals("到外沿时完全恢复原背景", Color.red(base), profile.last())
                assertEquals("正文之外没有整条泛白", base, bitmap.getPixel(pos[0] + Glass.dp(activity, 8), pos[1] + y))
            }
        } finally { bitmap.recycle() }

        main {
            // Bitmap 的软件画布会绕过实时模糊，仍应把正文平滑过渡到面板底色。
            val fallback = Bitmap.createBitmap(column.width, column.height, Bitmap.Config.ARGB_8888)
            try {
                column.draw(Canvas(fallback))
                val center = column.width / 2
                for ((edge, inward) in listOf(scroll.top to 1, scroll.bottom - 1 to -1)) {
                    val profile = listOf(30, 20, 12, 5, 0).map { dp ->
                        Color.red(fallback.getPixel(center, edge + inward * Glass.dp(activity, dp)))
                    }
                    assertEquals("软件绘制的中央内容清晰", 255, profile.first())
                    assertTrue("软件绘制逐步淡出 $inward：$profile",
                        profile.zipWithNext().all { (inner, outer) -> inner > outer })
                    assertTrue("软件绘制的外沿接近面板底色", abs(profile.last() - Color.red(base)) <= 4)
                }
            } finally { fallback.recycle() }
        }
    }

    private fun descendants(root: View): List<View> = listOf(root) + if (root is ViewGroup)
        (0 until root.childCount).flatMap { descendants(root.getChildAt(it)) } else emptyList()
    private fun screenshot(): Bitmap {
        // 模拟器和动画缩放会延后首帧，不能把仅有背景的入场前截图当作弹窗。
        val until = SystemClock.uptimeMillis() + 6_000L
        var ready = false
        while (!ready && SystemClock.uptimeMillis() < until) {
            main {
                val panel = dialog?.window?.decorView?.let(::descendants)
                    ?.filterIsInstance<DialogFrostedColumn>()?.singleOrNull()
                ready = panel != null && panel.width > 0 && panel.height > 0 &&
                    (panel.parent as View).alpha >= .999f
            }
            if (!ready) Thread.sleep(30)
        }
        assertTrue("截图前面板应已完成入场", ready)
        Thread.sleep(70)
        return ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand("screencap -p")
        ).use { requireNotNull(BitmapFactory.decodeStream(it)) }
    }
    private fun awaitSettled(condition: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 8_000L
        while (SystemClock.uptimeMillis() < until) {
            var ready = false
            main { ready = condition() }
            if (ready) return
            Thread.sleep(16)
        }
        fail("等待弹窗完成入场超时")
    }

    private fun main(work: () -> Unit) = instrumentation.runOnMainSync(work)
}
