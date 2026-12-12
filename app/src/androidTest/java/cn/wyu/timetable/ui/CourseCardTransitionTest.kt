package cn.wyu.timetable.ui

import android.app.Dialog
import android.content.Intent
import android.graphics.RectF
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ScrollView
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.Course
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.ui.timetable.TimetableGridView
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
import cn.wyu.timetable.ui.timetable.WeekPager
import cn.wyu.timetable.ui.dialog.DialogFrostedColumn
import cn.wyu.timetable.ui.dialog.DialogBackdrop
import cn.wyu.timetable.ui.dialog.DialogOrigin
import cn.wyu.timetable.ui.dialog.DialogOriginMotion
import cn.wyu.timetable.ui.dialog.GlassDialog

/** 真实点击网格卡片，记录最终渲染边界，覆盖展开、回收和来源失效。 */
@RunWith(AndroidJUnit4::class)
class CourseCardTransitionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val semester = "999302"
    private val saved = mutableMapOf<String, String>()
    private lateinit var animationScale: String
    private lateinit var activity: MainActivity
    private lateinit var page: TimetablePage
    private val grid get() = (field(page, "pager") as WeekPager).currentGrid
    private var ownsFixture = false

    @Before fun setUp() {
        animationScale = shell("settings get global animator_duration_scale").trim()
        shell("settings put global animator_duration_scale 1.0")
        main {
            assertNull(AppCore.courses.semesterLabel(semester))
            ownsFixture = true
            (listOf("selectedSemester", "examCheckedDate", "scheduleCheckedDate", "themeMode") +
                "lastWeek:$semester").forEach { saved[it] = AppCore.prefs.getString(it) }
            listOf("examCheckedDate", "scheduleCheckedDate").forEach {
                AppCore.prefs.putString(it, LocalDate.now(ZoneId.of("Asia/Shanghai")).toString())
            }
            AppCore.prefs.themeMode = "light"
            AppCore.courses.upsertSemester(SemesterInfo(semester, "卡片过渡测试", true, 2, 0))
            val monday = LocalDate.of(2042, 3, 3)
            for ((day, period) in listOf(1 to 1, 7 to 9)) {
                AppCore.courses.insert(StoredCourse(semester = semester, week = 1, dayOfWeek = day,
                    periodStart = period, periodEnd = period + 1, periods = setOf(period, period + 1),
                    name = "展开课程$day", date = monday.plusDays((day - 1).toLong()).toString(),
                    teacher = "测试教师", location = "测试教室"))
            }
            AppCore.courses.saveWeekDates(semester, 1, (1..7).map { it to monday.plusDays((it - 1).toLong()).toString() })
            AppCore.prefs.selectedSemester = semester
            AppCore.prefs.setLastWeek(semester, 1)
        }
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        main { page = field(activity, "timetablePage") as TimetablePage }
        await { field(page, "displayedSemester") == semester && courses().size == 2 && grid.width > 0 }
        await { android.animation.ValueAnimator.areAnimatorsEnabled() }
    }

    @After fun tearDown() {
        main {
            dialogs().forEach { it.dismiss() }
            if (::activity.isInitialized) activity.finish()
            if (ownsFixture) {
                AppCore.courses.deleteSemesterCourses(semester)
                AppCore.db.writableDatabase.delete("week_dates", "semester = ?", arrayOf(semester))
                AppCore.courses.deleteSemesters(listOf(semester))
            }
            saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
        }
        shell(if (animationScale == "null") "settings delete global animator_duration_scale"
            else "settings put global animator_duration_scale $animationScale")
    }

    @Test fun leftAndScrolledRightCardsExpandAndReturnToTheirOwnPositions() {
        for (day in listOf(1, 7)) {
            lateinit var course: Course
            main {
                activity.applyThemeInPlace(day == 7)
                course = courses().single { it.dayOfWeek == day }
                val scroll = field(page, "gridScroll") as ScrollView
                val rect = grid.courseCardBounds(course)!!
                scroll.scrollTo(0, if (day == 1) 0 else (rect.top - scroll.height / 3).toInt())
            }
            Thread.sleep(100)
            val trace = open(course)
            await { trace.openFrames.size >= 2 && resting(trace.panel) }
            main {
                assertNotNull(text(trace.dialog.window!!.decorView, "展开课程$day"))
                assertTrue("从卡片的位置放大 day=$day: ${trace.openFrames}",
                    trace.openFrames.any { it.width() < trace.panel.width * .99f })
                assertPath(trace.openFrames, trace.origin, settled(trace.panel))
                trace.closing = true
                // 分别验证系统返回键与外部点击，二者都应沿来源回收。
                if (day == 7) (trace.panel.parent as View).performClick()
            }
            if (day == 1) shell("input keyevent 4")
            await { !trace.dialog.isShowing }
            main {
                assertTrue("关闭时向对应卡片收缩", trace.closeFrames.any { it.width() < trace.panel.width * .6f })
                assertPath(trace.closeFrames, trace.origin, settled(trace.panel))
                assertTrue("原课程仍在原位置", grid.courseCardBounds(course) != null)
            }
        }
    }

    @Test fun courseAndEmptyCellCallbacksCarryTheirOwnCanvasCornerShapes() = main {
        val pager = field(page, "pager") as WeekPager
        var courseOrigin: DialogOrigin? = null
        var emptyOrigin: DialogOrigin? = null
        pager.setOnGridCallbacks(onCourse = { _, origin -> courseOrigin = origin },
            onEmpty = { _, _, origin -> emptyOrigin = origin })
        val course = courses().first { it.dayOfWeek == 1 }
        grid.onCourseClick!!.invoke(course)
        val bounds = grid.courseCardBounds(course)!!
        assertEquals("实际课程回调携带画布卡片圆角", grid.courseCardCornerRadius * 2f / minOf(bounds.width(), bounds.height()),
            courseOrigin!!.roundness()!!, .001f)
        grid.onEmptyCellClick!!.invoke(2, 3)
        assertEquals("空白单元格从直角区域开始", 0f, emptyOrigin!!.roundness()!!, 0f)
    }

    @Test fun closingDuringExpansionContinuesWithoutJumpingOrOpeningTwice() {
        lateinit var course: Course
        main { course = courses().first { it.dayOfWeek == 1 } }
        val trace = open(course)
        await { trace.openFrames.any { it.width() < trace.panel.width * .85f } }
        main {
            trace.closing = true
            GlassDialog.dismiss(trace.dialog)
            GlassDialog.dismiss(trace.dialog)
            grid.onCourseClick?.invoke(course)
            assertEquals("入场和退出期间都只保留一个详情", 1, dialogs().size)
        }
        await { !trace.dialog.isShowing }
        assertTrue(trace.closeFrames.isNotEmpty())
        main { assertPath(trace.closeFrames, trace.origin, settled(trace.panel)) }
    }

    @Test @androidx.test.filters.SdkSuppress(minSdkVersion = 29)
    fun sourceCoordinatesIncludeAncestorScaleTranslationAndWindowOffset() {
        main {
            val course = courses().first { it.dayOfWeek == 1 }
            val container = grid.parent as View
            container.scaleX = .8f; container.scaleY = .9f
            container.translationX = 17f; container.translationY = 23f
            val parent = activity.window.decorView
            val expected = grid.courseCardBounds(course)!!
            val visible = android.graphics.Rect()
            assertTrue(grid.getLocalVisibleRect(visible))
            assertTrue(expected.intersect(RectF(visible)))
            val matrix = android.graphics.Matrix()
            grid.transformMatrixToGlobal(matrix)
            matrix.mapRect(expected)
            matrix.reset()
            parent.transformMatrixToGlobal(matrix)
            val inverse = android.graphics.Matrix()
            assertTrue(matrix.invert(inverse))
            inverse.mapRect(expected)
            val actual = DialogOrigin(grid) { grid.courseCardBounds(course) }.boundsIn(parent)!!
            assertEquals(expected.left, actual.left, 2f)
            assertEquals(expected.top, actual.top, 2f)
            assertEquals(expected.right, actual.right, 2f)
            assertEquals(expected.bottom, actual.bottom, 2f)
        }
    }

    @Test fun missingSourceFallsBackAndNestedEditingKeepsTheDetailOpen() {
        lateinit var course: Course
        main { course = courses().first { it.dayOfWeek == 1 } }
        val trace = open(course)
        await { resting(trace.panel) }
        main { text(trace.dialog.window!!.decorView, "编辑")!!.performClick() }
        await { dialogs().size == 2 }
        main { text(dialogs().last().window!!.decorView, "取消")!!.performClick() }
        await { dialogs().size == 1 }
        main {
            assertTrue(trace.dialog.isShowing)
            assertTrue(resting(trace.panel))
            grid.setCourses(emptyList())
            trace.closing = true
            GlassDialog.dismiss(trace.dialog)
        }
        await { !trace.dialog.isShowing }
        main {
            assertTrue("来源消失后保持普通居中退场", trace.closeFrames.all {
                kotlin.math.abs(it.centerX() - settled(trace.panel).centerX()) < 2f
            })
        }
    }

    @Test fun backPreviewFollowsInputWithoutDistortingTextAndCancellationRestoresDetail() {
        lateinit var course: Course
        main { course = courses().first { it.dayOfWeek == 1 } }
        val trace = open(course)
        await { resting(trace.panel) }
        lateinit var motion: DialogOriginMotion
        lateinit var content: DialogFrostedColumn
        main {
            content = descendants(trace.dialog.window!!.decorView).filterIsInstance<DialogFrostedColumn>().single()
            motion = DialogOriginMotion(trace.panel, DialogOrigin(grid) { grid.courseCardBounds(course) })
            assertTrue(motion.enter())
        }
        await { resting(trace.panel) }
        main {
            motion.beginBack()
            motion.updateBack(.5f)
            assertTrue("手势事件内直接缩小", trace.panel.surfaceBounds().width() < trace.panel.width * .9f)
            val title = descendants(content).filterIsInstance<TextView>().first()
            assertEquals("文字保持等比", trace.panel.scaleX * title.scaleX,
                trace.panel.scaleY * title.scaleY, .0001f)
            assertEquals("材料层保持完整宽度", 1f, content.scaleX, 0f)
            assertEquals("材料层保持完整高度", 1f, content.scaleY, 0f)
            assertEquals("材料层不随文字淡出", 1f, content.alpha, 0f)
            val beforeCancel = trace.panel.scaleX
            motion.cancelBack()
            assertEquals("取消手势不跳帧", beforeCancel, trace.panel.scaleX, .0001f)
        }
        await { resting(trace.panel) }
        main {
            assertEquals(1f, content.scaleX, 0f)
            assertEquals(1f, content.scaleY, 0f)
            assertTrue(trace.dialog.isShowing)
        }
    }

    @Test @androidx.test.filters.SdkSuppress(minSdkVersion = 34)
    fun nativeEdgeBackGesturePreviewsAndCancelsWithoutClosingTheCourse() {
        org.junit.Assume.assumeTrue(shell("settings get secure navigation_mode").trim() == "2")
        lateinit var course: Course
        main { course = courses().first { it.dayOfWeek == 1 } }
        val trace = open(course)
        await { resting(trace.panel) }
        val previewed = edgeBack(commit = false) {
            trace.panel.surfaceBounds().width() < trace.panel.width * .99f
        }
        assertTrue("系统手势进行中即预览缩小", previewed)
        await { resting(trace.panel) }
        main { assertTrue("取消系统返回仍保留详情", trace.dialog.isShowing) }
    }

    @Test @androidx.test.filters.SdkSuppress(minSdkVersion = 34)
    fun nativeBackPreviewsWeekPickerBeforeCancelOrCommit() {
        org.junit.Assume.assumeTrue(shell("settings get secure navigation_mode").trim() == "2")
        main {
            val weekLine = field(page, "weekLine") as View
            generateSequence(weekLine) { it.parent as? View }.first { it.isClickable }.performClick()
        }
        await { dialogs().size == 1 }
        val picker = dialogPanel(0, "选择周次")
        val weekBefore = field(page, "viewedWeek")
        assertTrue("取消之前即可看到选周弹窗的预览", edgeBack(commit = false) { !resting(picker) })
        await { resting(picker) }
        assertTrue("提交之前即可看到选周弹窗的预览", edgeBack(commit = true, fromRight = true) { !resting(picker) })
        await { dialogs().isEmpty() }
        main { assertEquals(weekBefore, field(page, "viewedWeek")) }
    }

    @Test @androidx.test.filters.SdkSuppress(minSdkVersion = 34)
    fun nativeBackDiscardsOneLayerAtATimeWithoutSavingTheEditor() {
        org.junit.Assume.assumeTrue(shell("settings get secure navigation_mode").trim() == "2")
        lateinit var course: Course
        main { course = courses().first { it.dayOfWeek == 1 } }
        val trace = open(course)
        await { resting(trace.panel) }
        main { text(trace.dialog.window!!.decorView, "编辑")!!.performClick() }
        await { dialogs().size == 2 }
        val editor = dialogPanel(1, "编辑课程")
        lateinit var name: android.widget.EditText
        main {
            name = descendants(dialogs().last().window!!.decorView).filterIsInstance<android.widget.EditText>()
                .single { it.contentDescription == "课程名称" }
            name.setText("未保存的课程")
        }
        assertTrue("受保护的编辑表单也随手势收回", edgeBack(commit = false) { !resting(editor) })
        await { dialogs().size == 2 && resting(editor) }
        lateinit var date: TextView
        lateinit var initialDate: String
        main {
            val root = dialogs().last().window!!.decorView
            assertEquals("未保存的课程", name.text.toString())
            date = descendants(root).filterIsInstance<TextView>().single { it.contentDescription == "选择日期" }
            initialDate = date.text.toString()
            date.performClick()
        }
        await { dialogs().size == 3 }
        val calendar = dialogPanel(2, "选择日期")
        main {
            val root = dialogs().last().window!!.decorView
            descendants(root).single { it.contentDescription == "2042年3月4日" }.performClick()
        }
        assertTrue("只预览最上层日期弹窗", edgeBack(commit = true) { !resting(calendar) && resting(editor) })
        await { dialogs().size == 2 && resting(editor) }
        main { assertEquals(initialDate, date.text.toString()) }
        assertTrue("返回编辑表单也有跟手预览", edgeBack(commit = true, fromRight = true) { !resting(editor) })
        await { dialogs().size == 1 && resting(trace.panel) }
        main {
            assertTrue(trace.dialog.isShowing)
            assertNull(text(trace.dialog.window!!.decorView, "未保存的课程"))
            assertTrue(courses().any { it.name == course.name })
        }
    }

    @Test @androidx.test.filters.SdkSuppress(minSdkVersion = 34)
    fun nativeBackMovesAnUnanchoredDialogWithEitherEdge() {
        org.junit.Assume.assumeTrue(shell("settings get secure navigation_mode").trim() == "2")
        main {
            GlassDialog.show(activity, "删除确认", message = "保留当前内容", positive = "删除",
                onPositive = { fail("返回不可确认删除") }, dismissOnOutside = false, origin = null)
        }
        await { dialogs().size == 1 }
        val panel = dialogPanel(0, "删除确认")
        assertTrue(edgeBack(commit = false) { panel.translationX > panel.width * .015f && panel.scaleX < .97f })
        await { resting(panel) }
        var translation = 0f
        var scale = 1f
        val previewed = edgeBack(commit = true, fromRight = true) {
            translation = minOf(translation, panel.translationX / panel.width)
            scale = minOf(scale, panel.scaleX)
            translation < -.015f && scale < .97f
        }
        assertTrue("右侧手势预览，横移比例=$translation，缩放=$scale", previewed)
        await { dialogs().isEmpty() }
    }

    private fun dialogPanel(index: Int, title: String): View {
        lateinit var dialog: Dialog
        lateinit var panel: View
        main {
            dialog = dialogs()[index]
            val root = dialog.window!!.decorView
            assertNotNull(text(root, title))
            panel = descendants(root).filterIsInstance<DialogFrostedColumn>().single().parent as View
        }
        await { dialog.window!!.decorView.hasWindowFocus() && resting(panel) }
        return panel
    }

    private fun edgeBack(commit: Boolean, fromRight: Boolean = false, hasPreview: () -> Boolean): Boolean {
        val width = activity.resources.displayMetrics.widthPixels.toFloat()
        val y = activity.resources.displayMetrics.heightPixels * .5f
        val downAt = SystemClock.uptimeMillis()
        fun touch(action: Int, x: Float) {
            val finger = MotionEvent.PointerProperties().apply {
                id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER
            }
            val point = MotionEvent.PointerCoords().apply {
                this.x = if (fromRight) width - 1f - x else x
                this.y = y; pressure = 1f; size = 1f
            }
            MotionEvent.obtain(downAt, SystemClock.uptimeMillis(), action, 1,
                arrayOf(finger), arrayOf(point), 0, 0, 1f, 1f, 0, 0,
                android.view.InputDevice.SOURCE_TOUCHSCREEN, 0).also {
                assertTrue(instrumentation.uiAutomation.injectInputEvent(it, true))
                it.recycle()
            }
        }
        touch(MotionEvent.ACTION_DOWN, 1f)
        val steps = 11
        for (step in 1..steps) {
            touch(MotionEvent.ACTION_MOVE, width * .035f * step)
            Thread.sleep(20)
        }
        val previewDeadline = SystemClock.uptimeMillis() + 900
        var previewed = false
        do {
            main { previewed = hasPreview() }
            if (!previewed) Thread.sleep(20)
        } while (!previewed && SystemClock.uptimeMillis() < previewDeadline)
        if (commit) {
            touch(MotionEvent.ACTION_UP, width * .035f * steps)
        } else {
            for (step in (steps - 1) downTo 0) {
                touch(MotionEvent.ACTION_MOVE, maxOf(1f, width * .035f * step))
                Thread.sleep(20)
            }
            touch(MotionEvent.ACTION_UP, 1f)
        }
        return previewed
    }

    @Test fun disabledAnimationsShowFullDetailsAndDismissImmediately() {
        shell("settings put global animator_duration_scale 0")
        await { !android.animation.ValueAnimator.areAnimatorsEnabled() }
        lateinit var course: Course
        main { course = courses().first { it.dayOfWeek == 1 } }
        val trace = open(course)
        await { resting(trace.panel) }
        main {
            assertTrue("关闭动画后的可见帧不缩放：${trace.openFrames.map { it.width() }} / ${trace.panel.width}",
                trace.openFrames.all { kotlin.math.abs(it.width() - trace.panel.width) < 1f })
            GlassDialog.dismiss(trace.dialog)
            assertFalse(trace.dialog.isShowing)
        }
    }

    @Test @androidx.test.filters.SdkSuppress(minSdkVersion = 34)
    fun rightEdgeBackPreviewsTheCourseWithAnimatorScaleDisabled() {
        org.junit.Assume.assumeTrue(shell("settings get secure navigation_mode").trim() == "2")
        shell("settings put global animator_duration_scale 0")
        await { !android.animation.ValueAnimator.areAnimatorsEnabled() }
        lateinit var course: Course
        main { course = courses().first { it.dayOfWeek == 1 } }
        val trace = open(course)
        await { resting(trace.panel) && trace.dialog.window!!.decorView.hasWindowFocus() }
        assertTrue("关闭定时动画时，右侧手势仍能驱动课程详情预览",
            edgeBack(commit = false, fromRight = true) {
                trace.panel.surfaceBounds().width() < trace.panel.width * .95f && trace.panel.alpha < .97f
            })
        await { resting(trace.panel) && trace.dialog.isShowing }
        assertTrue("松手前预览，完成手势后关闭",
            edgeBack(commit = true, fromRight = true) {
                trace.panel.surfaceBounds().width() < trace.panel.width * .95f
            })
        await { !trace.dialog.isShowing }
    }

    @Test @androidx.test.filters.SdkSuppress(minSdkVersion = 31)
    fun backPreviewKeepsTheTimetableBlurStableUntilCommit() {
        lateinit var course: Course
        main { course = courses().first { it.dayOfWeek == 1 } }
        val trace = open(course)
        await { resting(trace.panel) }
        main {
            val hosts = DialogBackdrop::class.java.getDeclaredField("hosts")
                .apply { isAccessible = true }.get(null) as Map<*, *>
            val host = checkNotNull(hosts[activity.window.decorView])
            val initialBlur = field(host, "lastRadius") as Int
            assertTrue(initialBlur > 0)
            val back = checkNotNull(GlassDialog.backTarget(activity))
            back.startBack(-1)
            for (progress in listOf(0f, .25f, 1f, .65f, 0f, .9f)) {
                back.progressBack(progress)
                assertEquals("拖动与反向拖动都不替换背景模糊", initialBlur, field(host, "lastRadius"))
            }
            assertTrue(trace.panel.surfaceBounds().width() < trace.panel.width * .75f)
            back.cancelBack()
            assertEquals(initialBlur, field(host, "lastRadius"))
        }
        await { resting(trace.panel) }
        main {
            val back = checkNotNull(GlassDialog.backTarget(activity))
            back.startBack(-1)
            back.progressBack(.8f)
            back.commitBack()
        }
        await { !trace.dialog.isShowing }
    }

    @Test fun emptyCellEditorAndLongPressedWeekdayReturnToTheirOwnCanvasRegions() {
        val cell = grid.emptyCellBounds(2, 3)!!
        main {
            val now = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                MotionEvent.obtain(now, now, action, cell.centerX(), cell.centerY(), 0).also {
                    grid.onTouchEvent(it); it.recycle()
                }
            }
        }
        await { dialogs().isNotEmpty() }
        val editor = observe(DialogOrigin(grid) { grid.emptyCellBounds(2, 3) })
        await { resting(editor.panel) }
        main {
            assertNotNull(text(editor.dialog.window!!.decorView, "新增课程"))
            assertPath(editor.openFrames, editor.origin, settled(editor.panel))
            editor.closing = true
            text(editor.dialog.window!!.decorView, "取消")!!.performClick()
        }
        await { !editor.dialog.isShowing }
        main { assertPath(editor.closeFrames, editor.origin, settled(editor.panel)) }

        @Suppress("UNCHECKED_CAST")
        val header = (field(page, "weekdayHeaders") as Array<TimetableGridView>)[1]
        val bounds = header.headerDayBounds(2)!!
        val host = field(page, "weekdayHost") as View
        val now = SystemClock.uptimeMillis()
        fun touch(action: Int) = main {
            MotionEvent.obtain(now, SystemClock.uptimeMillis(), action, bounds.centerX(), bounds.centerY(), 0).also {
                host.dispatchTouchEvent(it); it.recycle()
            }
        }
        touch(MotionEvent.ACTION_DOWN)
        val picker = try {
            await { dialogs().isNotEmpty() }
            observe(DialogOrigin(header) { header.headerDayBounds(2) })
        } finally { touch(MotionEvent.ACTION_CANCEL) }
        await { resting(picker.panel) }
        main {
            assertNotNull(text(picker.dialog.window!!.decorView, "与哪一天调换课表"))
            assertPath(picker.openFrames, picker.origin, settled(picker.panel))
            picker.closing = true
            text(picker.dialog.window!!.decorView, "取消")!!.performClick()
        }
        await { !picker.dialog.isShowing }
        main { assertPath(picker.closeFrames, picker.origin, settled(picker.panel)) }
    }

    private class Trace(val dialog: Dialog, val panel: View, val origin: RectF) {
        var closing = false
        val openFrames = mutableListOf<RectF>()
        val closeFrames = mutableListOf<RectF>()
    }

    private fun open(course: Course): Trace {
        val source = DialogOrigin(grid) { grid.courseCardBounds(course) }
        return instrumentation.captureOpening(find = {
            dialogs().lastOrNull()?.let { observeOnMain(it, source) }
        }, action = {
            val rect = grid.courseCardBounds(course)!!
            val visible = android.graphics.Rect()
            assertTrue(grid.getLocalVisibleRect(visible))
            assertTrue(RectF(visible).intersect(rect))
            val now = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                MotionEvent.obtain(now, now, action, rect.centerX(), rect.centerY(), 0).also {
                    grid.onTouchEvent(it); it.recycle()
                }
            }
        })
    }

    private fun observe(source: DialogOrigin): Trace {
        lateinit var trace: Trace
        main { trace = observeOnMain(dialogs().last(), source) }
        return trace
    }

    private fun observeOnMain(dialog: Dialog, source: DialogOrigin): Trace {
        val panel = descendants(dialog.window!!.decorView).filterIsInstance<DialogFrostedColumn>().single().parent as View
        val origin = RectF()
        var located = false
        val trace = Trace(dialog, panel, origin)
        panel.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (!located) located = source.boundsIn(panel.parent as View, origin)
                if (!located) return true
                if (panel.width == 0 || panel.alpha == 0f) return true
                val rect = panel.surfaceBounds()
                (if (trace.closing) trace.closeFrames else trace.openFrames).add(rect)
                return true
            }
        })
        return trace
    }

    private fun assertPath(frames: List<RectF>, source: RectF, target: RectF) {
        assertTrue("采集到实际动画帧", frames.isNotEmpty())
        frames.forEach { frame ->
            val dx = target.centerX() - source.centerX()
            val dy = target.centerY() - source.centerY()
            val distance = dx * dx + dy * dy
            val progress = if (distance > 1f) ((frame.centerX() - source.centerX()) * dx +
                (frame.centerY() - source.centerY()) * dy) / distance else 0f
            assertTrue("窗口围绕真实卡片位置移动", progress in -.02f..1.02f)
            assertEquals(source.centerX() + (target.centerX() - source.centerX()) * progress, frame.centerX(), 3f)
            assertEquals(source.centerY() + (target.centerY() - source.centerY()) * progress, frame.centerY(), 3f)
        }
    }
    private fun settled(panel: View) = RectF(panel.left.toFloat(), panel.top.toFloat(), panel.right.toFloat(), panel.bottom.toFloat())
    private fun resting(panel: View) = panel.width > 0 && panel.alpha == 1f && panel.scaleX == 1f &&
        panel.scaleY == 1f && panel.translationX == 0f && panel.translationY == 0f
    @Suppress("UNCHECKED_CAST") private fun courses() = field(grid, "courses") as List<Course>
    private fun dialogs(): List<Dialog> {
        @Suppress("UNCHECKED_CAST") val refs = field(GlassDialog, "openDialogs") as List<WeakReference<Dialog>>
        return refs.mapNotNull { it.get()?.takeIf(Dialog::isShowing) }
    }
    private fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup)
        (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
    private fun text(view: View, value: String) = descendants(view).filterIsInstance<TextView>().firstOrNull { it.text.toString() == value }
    private fun field(instance: Any, name: String): Any? = instance.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(instance)
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun await(condition: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 6_000L
        while (SystemClock.uptimeMillis() < until) {
            var ready = false
            main { ready = condition() }
            if (ready) return
            Thread.sleep(15)
        }
        fail("等待课程卡片过渡超时")
    }
    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command)).bufferedReader().use { it.readText() }
}
