package cn.wyu.timetable.ui

import android.app.Activity
import android.app.Dialog
import android.app.Instrumentation
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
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
import cn.wyu.timetable.backup.BackupCodec
import cn.wyu.timetable.backup.BackupRepository
import cn.wyu.timetable.backup.BackupSection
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

/** 从真实入口观察渲染轨迹，覆盖异步结果、嵌套选择、长按和文件契约。 */
@RunWith(AndroidJUnit4::class)
class DialogOriginEntryTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private lateinit var activity: MainActivity
    private val saved = mutableMapOf<String, String>()
    private val monitors = mutableListOf<Instrumentation.ActivityMonitor>()
    private val files = mutableListOf<File>()

    @Before fun setUp() {
        main {
            listOf("examCheckedDate", "scheduleCheckedDate", "themeMode", "appFontPercent", "agendaTags")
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
        monitors.forEach(instrumentation::removeMonitor)
        main {
            dialogs().reversed().forEach(Dialog::dismiss)
            activity.finish()
            saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
            AgendaPage.discardPrewarm()
        }
        files.forEach(File::delete)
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

    @Test fun encryptedImportKeepsItsPageOriginAcrossFileResultAndUnlockTransition() {
        show(BottomPillBar.Tab.SETTINGS)
        val trigger = text(field(activity, "settingsPage") as View, "导入数据")!!
        reveal(trigger)
        val repository = BackupRepository(AppCore.db, AppCore.daySwaps)
        val payload = repository.capture(setOf(BackupSection.SETTINGS))
        val file = File(context.cacheDir, "origin-import.wyubak").also(files::add)
        file.writeBytes(BackupCodec.encode(payload, "origin-password"))
        monitors += instrumentation.addMonitor(IntentFilter(Intent.ACTION_OPEN_DOCUMENT).apply {
            addDataType("*/*"); addCategory(Intent.CATEGORY_OPENABLE)
        }, Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(Uri.fromFile(file))), true)
        val unlock = openFrom(trigger, "打开备份")
        val preview = openFrom(trigger, "导入数据") {
            descendants(unlock.root).filterIsInstance<EditText>().single().setText("origin-password")
            text(unlock.root, "继续")!!.performClick()
        }
        main { assertFalse("解锁弹窗退场结束才进入预览", unlock.dialog.isShowing) }
        close(preview, "取消")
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
        var source: RectF? = null
    }

    private fun openFrom(trigger: View, title: String, action: () -> Unit = { trigger.performClick() }): Trace {
        var observed: Trace? = null
        // 异步结果可能在另一个 UI 消息中创建窗口。普通 runOnMainSync 会被绘制屏障推迟，
        // 等看到标题时早期帧已经提交；提前观察窗口，在首次 traversal 之前安装帧监听。
        val handler = if (Build.VERSION.SDK_INT >= 28) Handler.createAsync(Looper.getMainLooper())
            else Handler(Looper.getMainLooper())
        val observer = object : Runnable {
            override fun run() {
                if (observed != null) return
                val dialog = dialogs().lastOrNull { text(it.window!!.decorView, title) != null }
                if (dialog != null) observed = traceOnMain(dialog, DialogOrigin(trigger))
                else handler.postDelayed(this, 1)
            }
        }
        try {
            main {
                observer.run()
                action()
                observer.run()
                assertNull("操作来源不泄漏到调用栈外", DialogOrigin.current)
            }
            await { observed != null }
        } finally { handler.removeCallbacks(observer) }
        val trace = observed!!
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
                assertTrue("退场收回触发位置", trace.closeFrames.any { it.width() < trace.panel.width * .65f || it.height() < trace.panel.height * .65f })
                assertPath(trace.closeFrames, trace.source!!, settled(trace.panel))
            }
        }
    }
    private fun assertPath(frames: List<RectF>, source: RectF, target: RectF) {
        assertTrue("记录到渲染帧", frames.isNotEmpty())
        frames.forEach { frame ->
            val progress = (frame.width() - source.width()) / (target.width() - source.width())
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
