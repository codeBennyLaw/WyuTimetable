package cn.wyu.timetable.ui

import android.app.Activity
import android.app.Dialog
import android.app.Instrumentation
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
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
import java.util.concurrent.Executor
import cn.wyu.timetable.ui.timetable.TimetablePage
import cn.wyu.timetable.ui.timetable.WeekPager
import cn.wyu.timetable.ui.agenda.AgendaPage
import cn.wyu.timetable.ui.agenda.AgendaTagChip
import cn.wyu.timetable.ui.academic.AcademicRecordPage
import cn.wyu.timetable.ui.dialog.DialogFrostedColumn
import cn.wyu.timetable.ui.dialog.DialogOrigin
import cn.wyu.timetable.ui.dialog.GlassDialog
import cn.wyu.timetable.ui.dialog.setOnDialogClickListener
import cn.wyu.timetable.ui.updates.ReleaseNotesDialog

/** 从真实入口观察渲染轨迹，覆盖异步结果、嵌套选择、长按和文件契约。 */
@RunWith(AndroidJUnit4::class)
class DialogOriginEntryTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private lateinit var activity: MainActivity
    private val saved = mutableMapOf<String, String>()

    @Before fun setUp() {
        main {
            listOf("examCheckedDate", "scheduleCheckedDate", "themeMode", "appFontPercent", "agendaTags", "selectedSemester")
                .forEach { saved[it] = AppCore.prefs.getString(it) }
            listOf("examCheckedDate", "scheduleCheckedDate").forEach {
                AppCore.prefs.putString(it, LocalDate.now(ZoneId.of("Asia/Shanghai")).toString())
            }
            AppCore.prefs.themeMode = "light"
            AppCore.prefs.appFontPercent = 100
            AppCore.prefs.putString("agendaTags", "来源测试")
        }
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
    }

    @After fun tearDown() {
        main {
            dialogs().reversed().forEach(Dialog::dismiss)
            activity.finish()
            saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
            AgendaPage.discardPrewarm()
        }
    }

    @Test fun weekListAndAsyncSemesterListUseTheirRespectiveHeaders() {
        val page = field(activity, "timetablePage") as TimetablePage
        val week = field(page, "weekLine") as? View
            ?: error("周次入口缺失")
        // weekTitle is the text inside the clickable combined header.
        val header = generateSequence(week) { it.parent as? View }.first { it.isClickable }
        openFrom(header, "选择周次").also { close(it, "取消") }
        main { AppCore.courses.upsertSemester(cn.wyu.timetable.data.SemesterInfo("999303", "来源测试学期", true, 0, 0)) }
        try {
            val semester = field(page, "semesterChip") as View
            openFrom(semester, "选择学期").also { close(it, "取消") }
        } finally { main { AppCore.courses.deleteSemesters(listOf("999303")) } }
    }

    @Test fun drawnCourseCardAndItsEditorUseTheCardAndImmediateEditButton() {
        val code = "999304"
        assertTrue(AppCore.courses.allRows(code).isEmpty())
        val date = LocalDate.of(2043, 3, 2).with(java.time.DayOfWeek.MONDAY)
        val lastWeek = AppCore.prefs.getString("lastWeek:$code")
        try {
            AppCore.courses.upsertSemester(cn.wyu.timetable.data.SemesterInfo(code, "转场验收学期", false, 1, 0))
            val id = AppCore.courses.insert(cn.wyu.timetable.data.StoredCourse(semester = code, week = 1,
                dayOfWeek = 1, periodStart = 1, periodEnd = 2, periods = setOf(1, 2), name = "卡片转场验收",
                teacher = "测试教师", location = "测试教室", date = date.toString(), identityKey = "origin-audit-card"))
            AppCore.courses.saveWeekDates(code, 1, (1..7).map { it to date.plusDays((it - 1).toLong()).toString() })
            val page = field(activity, "timetablePage") as TimetablePage
            val pager = field(page, "pager") as WeekPager
            main { page.selectSemester(code) }
            lateinit var course: cn.wyu.timetable.Course
            await {
                @Suppress("UNCHECKED_CAST") val courses = field(pager.currentGrid, "courses") as List<cn.wyu.timetable.Course>
                courses.firstOrNull { it.sourceId == id }?.let { course = it; pager.currentGrid.courseCardBounds(it) != null } == true
            }
            val grid = pager.currentGrid
            val source = DialogOrigin(grid) { grid.courseCardBounds(course) }.withCornerRadius(grid.courseCardCornerRadius)
            val detail = instrumentation.captureOpening(find = {
                dialogs().lastOrNull { text(it.window!!.decorView, "课程") != null }?.let { traceOnMain(it, source) }
            }, action = {
                val bounds = grid.courseCardBounds(course)!!
                val now = SystemClock.uptimeMillis()
                for (event in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
                    val touch = android.view.MotionEvent.obtain(now, now + if (event == android.view.MotionEvent.ACTION_UP) 40 else 0,
                        event, bounds.centerX(), bounds.centerY(), 0)
                    try { assertTrue(grid.dispatchTouchEvent(touch)) } finally { touch.recycle() }
                }
            })
            assertOpening(detail)
            close(openFrom(text(detail.root, "编辑")!!, "编辑课程"), "取消")
            close(detail, "")
        } finally {
            main { dialogs().asReversed().forEach(Dialog::dismiss) }
            AppCore.courses.deleteSemesterCourses(code)
            AppCore.courses.deleteSemesters(listOf(code))
            AppCore.db.writableDatabase.delete("week_dates", "semester = ?", arrayOf(code))
            AppCore.prefs.putString("lastWeek:$code", lastWeek)
        }
    }

    @Test fun examSemesterAndSortMenusUseTheirActualSeparateControls() {
        show(BottomPillBar.Tab.AGENDA)
        val more = field(activity, "morePage") as ViewGroup
        main { described(more, "更多：考试")!!.performClick() }
        lateinit var page: AcademicRecordPage
        await { descendants(more).filterIsInstance<AcademicRecordPage>().firstOrNull { it.tab == MoreTab.EXAMS }?.let {
            page = it; resting(it) && it.clipBounds == null
        } == true }
        val sort = (field(page, "sort") as ViewGroup).getChildAt(0)
        close(openFrom(sort, "排序"), "")
        close(openFrom(field(page, "filter") as View, "选择学期"), "取消")
    }

    @Test fun agendaAddDateTimeAndTagDialogsReturnThroughEachImmediateTrigger() {
        show(BottomPillBar.Tab.AGENDA)
        val page = field(activity, "agendaPage")!!
        val add = field(page, "addButton") as View
        val editor = openFrom(add, "新增日程")
        for (caption in listOf("选择日期", "开始时间", "结束时间")) {
            val trigger = described(editor.root, caption)!!
            reveal(trigger)
            val title = if (caption == "选择日期") caption else "选择$caption"
            close(openFrom(trigger, title), "取消")
            main { assertTrue(editor.dialog.isShowing); assertTrue(resting(editor.panel)) }
        }
        val chip = descendants(editor.root).filterIsInstance<AgendaTagChip>().single()
        reveal(chip)
        val picker = openFrom(chip, "选择标签")
        close(openFrom(text(picker.root, "新建")!!, "新增标签"), "取消")
        main { (described(picker.root, "搜索标签") as EditText).setText("来源测试") }
        await { descendants(picker.root).filterIsInstance<AgendaTagChip>().size == 1 }
        val custom = descendants(picker.root).filterIsInstance<AgendaTagChip>().single()
        reveal(custom)
        val confirmation = openFrom(custom, "删除标签？") {
            assertTrue(custom.performAccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK, null))
        }
        close(confirmation, "取消")
        close(picker, "取消")
        close(editor, "取消")
    }

    @Test fun replacingSelectedTagChipsStillAnimatesThePickerBackToItsSource() {
        show(BottomPillBar.Tab.AGENDA)
        val editor = openFrom(field(field(activity, "agendaPage")!!, "addButton") as View, "新增日程")
        val chip = descendants(editor.root).filterIsInstance<AgendaTagChip>().single()
        reveal(chip)
        val picker = openFrom(chip, "选择标签")
        main { (described(picker.root, "搜索标签") as EditText).setText("来源测试") }
        await { descendants(picker.root).filterIsInstance<AgendaTagChip>().size == 1 }
        main { descendants(picker.root).filterIsInstance<AgendaTagChip>().single().performClick() }
        close(picker, "完成")
        main {
            assertFalse("原来的加号已替换", chip.isAttachedToWindow)
            assertTrue(editor.dialog.isShowing)
        }
        close(editor, "取消")
    }

    @Test fun manualUpdateResultKeepsTheFooterOriginAfterTheFirstDialogHasGone() {
        show(BottomPillBar.Tab.SETTINGS)
        val settings = field(activity, "settingsPage") as View
        val trigger = described(settings, "检查更新")!!
        reveal(trigger)
        val choices = openFrom(trigger, "检查更新")
        main { text(choices.root, "模拟有更新")!!.performClick() }
        await { dialogs().any { text(it.window!!.decorView, "发现新版本") != null } }
        val result = trace(dialogs().last(), DialogOrigin(trigger))
        assertOpening(result)
        main { assertFalse(choices.dialog.isShowing); assertNull(DialogOrigin.current) }
        close(result, "稍后")
        // A later automatic prompt must not inherit this footer's origin.
        lateinit var automatic: Trace
        main {
            automatic = traceOnMain(GlassDialog.show(activity, "自动提示", positive = "关闭", negative = null), null)
        }
        await { resting(automatic.panel) }
        assertTrue(automatic.openFrames.all { it.width() >= automatic.panel.width * .92f })
        close(automatic, "关闭", anchored = false)
    }

    @Test fun releaseDetailsReturnToTheVersionRowAndDirectoryReturnsToItsButton() {
        show(BottomPillBar.Tab.SETTINGS)
        val trigger = described(field(activity, "settingsPage") as View, "更新日志")!!
        reveal(trigger)
        lateinit var directory: Dialog
        lateinit var directoryTrace: Trace
        main {
            DialogOrigin.withOrigin(DialogOrigin(trigger)) {
                directory = ReleaseNotesDialog.show(activity, ReleaseUpdates.NotesPage(listOf(
                    ReleaseUpdates.ReleaseNote("v9.0.0", "## 更新内容\n\n- 示例更新。", 1, java.time.Instant.now())
                ), null), Executor { it.run() })
            }
            // 同一次主线程操作内记录，避免在第一帧之后才挂载观察者。
            directoryTrace = traceOnMain(directory, DialogOrigin(trigger))
        }
        assertOpening(directoryTrace)
        val row = described(directoryTrace.root, "查看 v9.0.0 更新日志")!!
        close(openFrom(row, "v9.0.0 更新日志"), "")
        close(directoryTrace, "")
    }

    @Test fun internallyScrolledButtonKeepsItsVisualOriginUnderAncestorTransforms() {
        lateinit var host: android.widget.FrameLayout
        lateinit var button: android.widget.Button
        main {
            host = android.widget.FrameLayout(activity)
            activity.addContentView(host, ViewGroup.LayoutParams(-1, -1))
            button = android.widget.Button(activity).apply {
                text = "选择时间"
                setSingleLine()
                setOnDialogClickListener {
                    GlassDialog.show(activity, "按钮来源", message = "测试内容", positive = "关闭", negative = null)
                }
            }
            host.addView(button, android.widget.FrameLayout.LayoutParams(280, 120).apply { leftMargin = 180; topMargin = 300 })
        }
        await { button.width > 0 }
        main {
            host.scaleX = .85f; host.scaleY = .9f
            button.scaleX = 1.1f; button.translationY = 23f
            button.scrollTo(20_000, 300)
            val expected = Rect()
            assertTrue(button.getGlobalVisibleRect(expected))
            val actual = DialogOrigin(button).boundsIn(activity.window.decorView)!!
            assertEquals(expected.left.toFloat(), actual.left, 2f)
            assertEquals(expected.top.toFloat(), actual.top, 2f)
            assertEquals(expected.right.toFloat(), actual.right, 2f)
            assertEquals(expected.bottom.toFloat(), actual.bottom, 2f)
        }
        close(openFrom(button, "按钮来源"), "关闭")
        main { (host.parent as ViewGroup).removeView(host) }
    }

    private class Trace(val dialog: Dialog, val panel: View, val origin: DialogOrigin?) {
        val root get() = dialog.window!!.decorView
        var closing = false
        val openFrames = mutableListOf<RectF>()
        val closeFrames = mutableListOf<RectF>()
        val openScales = mutableListOf<Float>()
        val closeScales = mutableListOf<Float>()
        val openAlpha = mutableListOf<Float>()
        val closeAlpha = mutableListOf<Float>()
        var source: RectF? = null
    }

    private fun openFrom(trigger: View, title: String, action: () -> Unit = { trigger.performClick() }): Trace {
        val trace = instrumentation.captureOpening(find = {
            dialogs().lastOrNull { text(it.window!!.decorView, title) != null }
                ?.let { traceOnMain(it, DialogOrigin(trigger)) }
        }, action = {
            action()
            assertNull("操作来源不泄漏到调用栈外", DialogOrigin.current)
        })
        assertOpening(trace)
        return trace
    }
    private fun trace(dialog: Dialog, origin: DialogOrigin?): Trace {
        lateinit var trace: Trace
        main { trace = traceOnMain(dialog, origin) }
        return trace
    }
    private fun traceOnMain(dialog: Dialog, origin: DialogOrigin?): Trace {
        val panel = descendants(dialog.window!!.decorView).filterIsInstance<DialogFrostedColumn>().single().parent as View
        val trace = Trace(dialog, panel, origin)
        panel.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (panel.width == 0 || panel.alpha == 0f) return true
                val rect = panel.surfaceBounds()
                (if (trace.closing) trace.closeFrames else trace.openFrames).add(rect)
                assertEquals("整个真实窗口等比缩放", panel.scaleX, panel.scaleY, .0001f)
                (if (trace.closing) trace.closeScales else trace.openScales).add(panel.scaleX)
                (if (trace.closing) trace.closeAlpha else trace.openAlpha).add(panel.alpha)
                return true
            }
        })
        return trace
    }
    private fun assertOpening(trace: Trace) {
        await { resting(trace.panel) }
        main {
            trace.source = trace.origin!!.boundsIn(trace.panel.parent as View)
            val sourceView = (field(trace.origin, "source") as WeakReference<*>).get() as View
            val debug = generateSequence(sourceView) { it.parent as? View }.joinToString(" -> ") {
                val visible = Rect()
                "${it.javaClass.simpleName}(attached=${it.isAttachedToWindow}, shown=${it.isShown}, size=${it.width}x${it.height}, localVisible=${it.getLocalVisibleRect(visible)}:$visible, scroll=${it.scrollX},${it.scrollY})"
            }
            assertNotNull("触发入口可见 title=${descendants(trace.root).filterIsInstance<TextView>().first().text}, $debug", trace.source)
            assertTrue("展开过程必须缩放真实窗口，不能只有裁切变化：${descendants(trace.root).filterIsInstance<TextView>().first().text}" +
                " source=${trace.source} target=${settled(trace.panel)} scales=${trace.openScales}", trace.openScales.any { it > 0f && kotlin.math.abs(it - 1f) > .02f })
            assertTrue("展开过程存在实际透明度过渡", trace.openAlpha.any { it > 0f && it < .98f })
            val dx = settled(trace.panel).centerX() - trace.source!!.centerX()
            val dy = settled(trace.panel).centerY() - trace.source!!.centerY()
            val distance = dx * dx + dy * dy
            if (distance > 80f * 80f) assertTrue("靠近入口时表面已经可辨，不能透明地移动到中央才出现",
                trace.openFrames.indices.any { i ->
                    val frame = trace.openFrames[i]
                    val progress = ((frame.centerX() - trace.source!!.centerX()) * dx +
                        (frame.centerY() - trace.source!!.centerY()) * dy) / distance
                    progress in 0f.. .45f && trace.openAlpha[i] >= .15f
                })
            assertTrue("从触发控件放大而非居中淡入 title=${descendants(trace.root).filterIsInstance<TextView>().first().text}" +
                " source=${trace.source} target=${settled(trace.panel)} frames=${trace.openFrames}",
                trace.openFrames.any { it.width() < trace.panel.width * .9f || it.height() < trace.panel.height * .8f })
            assertPath(trace.openFrames, trace.source!!, settled(trace.panel))
        }
    }
    private fun close(trace: Trace, action: String, anchored: Boolean = true) {
        main {
            trace.closing = true
            trace.source = trace.origin?.boundsIn(trace.panel.parent as View)
            if (action.isEmpty()) GlassDialog.dismiss(trace.dialog) else text(trace.root, action)!!.performClick()
        }
        await { !trace.dialog.isShowing }
        main {
            if (anchored) {
                assertTrue("收回过程必须缩放真实窗口", trace.closeScales.any { it > 0f && kotlin.math.abs(it - 1f) > .02f })
                assertTrue("收回过程存在实际透明度过渡", trace.closeAlpha.any { it > 0f && it < .98f })
                assertTrue("退场收回触发位置", trace.closeFrames.any { it.width() < trace.panel.width * .65f || it.height() < trace.panel.height * .65f })
                assertPath(trace.closeFrames, trace.source!!, settled(trace.panel))
            }
            val frames = org.json.JSONObject().apply {
                fun pose(bounds: RectF) = org.json.JSONArray(listOf(bounds.left, bounds.top, bounds.right, bounds.bottom))
                put("source", trace.source?.let(::pose)); put("expanded", pose(settled(trace.panel)))
                put("opening", org.json.JSONArray(trace.openFrames.mapIndexed { i, bounds -> org.json.JSONObject().apply {
                    put("bounds", pose(bounds)); put("scale", trace.openScales[i]); put("alpha", trace.openAlpha[i])
                } }))
                put("closing", org.json.JSONArray(trace.closeFrames.mapIndexed { i, bounds -> org.json.JSONObject().apply {
                    put("bounds", pose(bounds)); put("scale", trace.closeScales[i]); put("alpha", trace.closeAlpha[i])
                } }))
            }
            val title = descendants(trace.root).filterIsInstance<TextView>().firstOrNull()?.text?.toString().orEmpty()
                .replace(Regex("[^\\p{L}\\p{N}_.-]"), "_")
            File(activity.getExternalFilesDir(null), "origin-audit-$title.json").writeText(frames.toString(2))
        }
    }
    private fun assertPath(frames: List<RectF>, source: RectF, target: RectF) {
        assertTrue("记录到渲染帧", frames.isNotEmpty())
        frames.forEach { frame ->
            val dx = target.centerX() - source.centerX()
            val dy = target.centerY() - source.centerY()
            val distance = dx * dx + dy * dy
            val progress = if (distance > 1f) ((frame.centerX() - source.centerX()) * dx +
                (frame.centerY() - source.centerY()) * dy) / distance else 0f
            assertTrue("窗口围绕实际入口移动", progress in -.02f..1.02f)
            assertEquals(source.centerX() + (target.centerX() - source.centerX()) * progress, frame.centerX(), 4f)
            assertEquals(source.centerY() + (target.centerY() - source.centerY()) * progress, frame.centerY(), 4f)
        }
    }
    private fun reveal(view: View) {
        await { view.width > 0 && view.height > 0 }
        main { view.requestRectangleOnScreen(Rect(0, 0, view.width, view.height), true) }
        await { val visible = Rect(); view.getGlobalVisibleRect(visible) && visible.height() >= view.height * .9f }
        Thread.sleep(80)
    }
    private fun show(tab: BottomPillBar.Tab) {
        main {
            MainActivity::class.java.getDeclaredMethod("show", BottomPillBar.Tab::class.java, LocalDate::class.java)
                .apply { isAccessible = true }.invoke(activity, tab, null)
        }
        Thread.sleep(350)
    }
    private fun resting(panel: View) = panel.width > 0 && panel.alpha == 1f && panel.scaleX == 1f && panel.scaleY == 1f
    private fun settled(panel: View) = RectF(panel.left.toFloat(), panel.top.toFloat(), panel.right.toFloat(), panel.bottom.toFloat())
    private fun dialogs(): List<Dialog> {
        @Suppress("UNCHECKED_CAST") val refs = field(GlassDialog, "openDialogs") as List<WeakReference<Dialog>>
        return refs.mapNotNull { it.get()?.takeIf(Dialog::isShowing) }
    }
    private fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup)
        (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
    private fun text(view: View, value: String) = descendants(view).filterIsInstance<TextView>().firstOrNull { it.text.toString() == value }
    private fun described(view: View, value: String) = descendants(view).firstOrNull { it.contentDescription?.toString() == value }
    private fun field(instance: Any, name: String): Any? = instance.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(instance)
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun await(condition: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 8_000L
        while (SystemClock.uptimeMillis() < until) {
            var ready = false
            main { ready = condition() }
            if (ready) return
            Thread.sleep(12)
        }
        fail("等待弹窗操作超时")
    }
}
