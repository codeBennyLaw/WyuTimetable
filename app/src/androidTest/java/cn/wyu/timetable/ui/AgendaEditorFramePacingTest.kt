package cn.wyu.timetable.ui

import android.app.Dialog
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.ViewTreeObserver
import android.graphics.RenderNode
import android.widget.EditText
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.data.ManualAgenda
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.ref.WeakReference
import java.time.LocalDate
import java.time.ZoneId
import java.util.Collections
import java.util.concurrent.atomic.AtomicLong
import cn.wyu.timetable.ui.agenda.AgendaEditDialog
import cn.wyu.timetable.ui.agenda.AgendaPage
import cn.wyu.timetable.ui.dialog.DialogBackdrop
import cn.wyu.timetable.ui.dialog.DialogFrostedColumn
import cn.wyu.timetable.ui.dialog.GlassDialog
import cn.wyu.timetable.ui.dialog.setOnDialogClickListener

/** 从真实日程编辑入口反复开合，保留每一帧的 UI / GPU 数据，供同环境前后对比。 */
@RunWith(AndroidJUnit4::class)
@androidx.test.filters.SdkSuppress(minSdkVersion = 33)
class AgendaEditorFramePacingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private data class Pose(val cycle: Int, val phase: String, val time: Long, val progress: Float,
        val alpha: Float, val screenScale: Float, val textureWidth: Int, val textureHeight: Int)

    @Test fun recordOpeningAndClosingTheExistingAgendaEditor() {
        val date = LocalDate.now(ZoneId.of("Asia/Shanghai"))
        val theme = InstrumentationRegistry.getArguments().getString("frameTheme", "light").let {
            require(it == "light" || it == "dark")
            it
        }
        val saved = listOf("examCheckedDate", "scheduleCheckedDate", "themeMode", "appFontPercent", "agendaTags")
            .associateWith { AppCore.prefs.getString(it) }
        val task = ManualAgenda(title = "编辑转场验收", date = date.toString(), startTime = "23:45", endTime = "23:59",
            location = "转场测试地点", tags = listOf("课程", "实验"))
        val id = AppCore.agendaTasks.save(task)
        val rowsPerDay = InstrumentationRegistry.getArguments().getString("agendaRows", "1").toInt().coerceIn(1, 12)
        val backgroundIds = mutableListOf<Long>()
        if (rowsPerDay > 1) for (offset in -1L..1L) for (row in 1..rowsPerDay) {
            if (offset == 0L && row == 1) continue
            backgroundIds += AppCore.agendaTasks.save(task.copy(id = 0,
                title = "验证背景日程$row：课程列表与多标签的实时取样", date = date.plusDays(offset).toString(),
                tags = listOf("课程", "实验", "线上")))
        }
        main {
            listOf("examCheckedDate", "scheduleCheckedDate").forEach { AppCore.prefs.putString(it, date.toString()) }
            AppCore.prefs.themeMode = theme
            AppCore.prefs.appFontPercent = 100
        }
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        val worker = HandlerThread("AgendaEditorFrames").apply { start() }
        val samples = Collections.synchronizedList(mutableListOf<JSONObject>())
        val backgroundSamples = Collections.synchronizedList(mutableListOf<JSONObject>())
        val phaseTimings = Collections.synchronizedList(mutableListOf<Pair<String, FrameTiming>>())
        val refreshRate = activity.window.decorView.display?.refreshRate?.takeIf { it > 0f } ?: 60f
        val displayBudget = (1_000_000_000 / refreshRate).toLong()
        val poses = mutableListOf<Pose>()
        val mode = InstrumentationRegistry.getArguments().getString("frameMode", "normal")
        val underlay = InstrumentationRegistry.getArguments().getString("underlay", "agenda")
        try {
            main { (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.AGENDA) }
            await { (field(activity, "agendaPage") as? AgendaPage)?.width?.let { it > 0 } == true }
            main { (field(activity, "agendaPage") as AgendaPage).refresh() }
            await { taskEntry(activity.window.decorView, task.title)?.getGlobalVisibleRect(android.graphics.Rect()) == true }
            if (underlay != "agenda") main {
                val original = taskEntry(activity.window.decorView, task.title)!!
                val point = IntArray(2).also(original::getLocationInWindow)
                (field(activity, "pill") as BottomPillBar).onTab!!(when (underlay) {
                    "settings" -> BottomPillBar.Tab.SETTINGS
                    else -> BottomPillBar.Tab.TIMETABLE
                })
                // 同一尺寸、同一窗口坐标的测试入口，只更换背后的页面以隔离取样链。
                activity.addContentView(View(activity).apply {
                    contentDescription = "编辑日程"
                    setOnDialogClickListener { AgendaEditDialog.show(activity, date, task.copy(id = id)) {} }
                }, android.widget.FrameLayout.LayoutParams(original.width, original.height).apply {
                    leftMargin = point[0]; topMargin = point[1]
                })
            }
            Thread.sleep(800)
            repeat(6) { cycle ->
                val closeStart = AtomicLong(Long.MAX_VALUE)
                fun phaseAt(time: Long) = if (time < closeStart.get()) "展开" else "收回"
                val listener = Window.OnFrameMetricsAvailableListener { _, frame, dropped ->
                    val phase = phaseAt(frame.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP))
                    val timing = FrameTiming.from(frame, displayBudget)
                    phaseTimings += phase to timing
                    samples += JSONObject().put("cycle", cycle).put("phase", phase).put("droppedReports", dropped)
                        .put("vsync", frame.getMetric(FrameMetrics.VSYNC_TIMESTAMP))
                        .put("total", timing.total).put("budget", timing.budget)
                        .put("layout", frame.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION))
                        .put("input", frame.getMetric(FrameMetrics.INPUT_HANDLING_DURATION))
                        .put("animation", frame.getMetric(FrameMetrics.ANIMATION_DURATION))
                        .put("sync", frame.getMetric(FrameMetrics.SYNC_DURATION))
                        .put("command", frame.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION))
                        .put("swap", frame.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION))
                        .put("delay", frame.getMetric(FrameMetrics.UNKNOWN_DELAY_DURATION))
                        .put("draw", frame.getMetric(FrameMetrics.DRAW_DURATION))
                        .put("gpu", frame.getMetric(FrameMetrics.GPU_DURATION))
                }
                val backgroundListener = Window.OnFrameMetricsAvailableListener { _, frame, _ ->
                    backgroundSamples += JSONObject().put("cycle", cycle)
                        .put("phase", phaseAt(frame.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP)))
                        .put("total", frame.getMetric(FrameMetrics.TOTAL_DURATION))
                        .put("gpu", frame.getMetric(FrameMetrics.GPU_DURATION))
                }
                lateinit var entry: View
                main {
                    activity.window.addOnFrameMetricsAvailableListener(backgroundListener, Handler(worker.looper))
                    entry = if (underlay == "agenda") taskEntry(activity.window.decorView, task.title)!!
                        else descendants(activity.window.decorView).first { it.contentDescription == "编辑日程" && it.isShown }
                    entry.performClick()
                }
                await { dialogs().isNotEmpty() }
                lateinit var dialog: Dialog
                lateinit var isolate: ViewTreeObserver.OnPreDrawListener
                lateinit var observe: ViewTreeObserver.OnDrawListener
                main {
                    dialog = dialogs().last()
                    val views = descendants(dialog.window!!.decorView)
                    val column = views.filterIsInstance<DialogFrostedColumn>().single()
                    val panel = column.parent as View
                    if (mode == "frozenBackdrop") {
                        @Suppress("UNCHECKED_CAST") val hosts = DialogBackdrop::class.java.getDeclaredField("hosts")
                            .apply { isAccessible = true }.get(null) as Map<View, Any>
                        val host = hosts[activity.window.decorView]!!
                        activity.window.decorView.overlay.remove(field(host, "scrim") as android.graphics.drawable.Drawable)
                        host.javaClass.getDeclaredField("scrim").apply { isAccessible = true }.set(host,
                            object : android.graphics.drawable.ColorDrawable() { override fun setColor(color: Int) = Unit })
                        host.javaClass.getDeclaredField("maxRadius").apply { isAccessible = true }.setInt(host, 0)
                    }
                    if (mode == "withoutPanelBlur") (panel as com.qmdeve.liquidglass.widget.LiquidGlassView).setBlurRadius(0f)
                    val glassHosts = views.filterIsInstance<com.qmdeve.liquidglass.widget.LiquidGlassView>()
                    val panelGroup = panel as ViewGroup
                    var implementation: Any? = null
                    isolate = ViewTreeObserver.OnPreDrawListener {
                        if (implementation == null) for (index in 0 until panelGroup.childCount) {
                            val child = panelGroup.getChildAt(index)
                            if (child.javaClass.name == "com.qmdeve.liquidglass.LiquidGlass") implementation = field(child, "impl")
                        }
                        when (mode) {
                            "withoutBackdrop" -> activity.window.decorView.setRenderEffect(null)
                            "opaquePanel" -> panel.alpha = 1f
                            "withoutGlass" -> glassHosts.forEach { host ->
                                for (index in 0 until host.childCount) {
                                    val child = host.getChildAt(index)
                                    if (child.javaClass.name == "com.qmdeve.liquidglass.LiquidGlass") child.visibility = View.INVISIBLE
                                }
                            }
                            "withoutPanelGlass" -> for (index in 0 until panelGroup.childCount) {
                                val child = panelGroup.getChildAt(index)
                                if (child.javaClass.name == "com.qmdeve.liquidglass.LiquidGlass") child.visibility = View.INVISIBLE
                            }
                            "withoutEdges" -> {
                                val renderer = field(column, "renderer")!!
                                listOf("top", "bottom").forEach { (field(field(renderer, it)!!, "node") as RenderNode).setRenderEffect(null) }
                            }
                        }
                        true
                    }
                    observe = ViewTreeObserver.OnDrawListener {
                        val node = implementation?.let { field(it, "node") as RenderNode }
                        if (panel.width > 0 && panel.height > 0 && implementation != null && node?.hasDisplayList() == true) {
                            val originScale = maxOf(entry.width.toFloat() / panel.width, entry.height.toFloat() / panel.height)
                            val progress = ((panel.scaleX - originScale) / (1f - originScale)).coerceIn(0f, 1f)
                            val frameTime = System.nanoTime()
                            poses += Pose(cycle, phaseAt(frameTime), frameTime, progress, panel.alpha, panel.scaleX,
                                node.width, node.height)
                        }
                    }
                    dialog.window!!.decorView.viewTreeObserver.addOnPreDrawListener(isolate)
                    dialog.window!!.decorView.viewTreeObserver.addOnDrawListener(observe)
                    dialog.window!!.addOnFrameMetricsAvailableListener(listener, Handler(worker.looper))
                }
                Thread.sleep(650)
                main {
                    val edits = descendants(dialog.window!!.decorView).filterIsInstance<EditText>()
                    assertTrue("编辑内容不能在转场中丢失", edits.any { it.text.toString() == task.title })
                    assertTrue(edits.any { it.text.toString() == task.location })
                    closeStart.set(System.nanoTime())
                    descendants(dialog.window!!.decorView).filterIsInstance<TextView>().single { it.text == "取消" }.performClick()
                }
                await { !dialog.isShowing }
                main {
                    dialog.window!!.removeOnFrameMetricsAvailableListener(listener)
                    activity.window.removeOnFrameMetricsAvailableListener(backgroundListener)
                    dialog.window!!.decorView.viewTreeObserver.removeOnPreDrawListener(isolate)
                    dialog.window!!.decorView.viewTreeObserver.removeOnDrawListener(observe)
                }
                Thread.sleep(150)
            }
            assertTrue("必须记录实际编辑窗口帧", samples.size > 20)
            if (mode == "normal") {
                assertTrue("窗口在靠近入口时就已可辨", poses.any { it.progress < .2f && it.alpha > .1f })
                assertTrue("完全展开后仍实际绘制窗口", poses.any { it.progress == 1f && it.alpha == 1f })
            }
            val file = java.io.File(instrumentation.targetContext.cacheDir, "agenda-editor-frames.json")
            val summary = JSONObject()
            synchronized(phaseTimings) {
                phaseTimings.groupBy({ it.first }, { it.second }).forEach { (phase, timings) ->
                    summary.put(phase, frameTimingSummary(timings))
                }
            }
            synchronized(samples) { file.writeText(JSONObject().put("mode", mode).put("underlay", underlay)
                .put("rowsPerDay", rowsPerDay).put("theme", theme).put("refreshRate", refreshRate.toDouble())
                .put("summary", summary).put("frames", JSONArray(samples))
                .put("backgroundFrames", JSONArray(backgroundSamples))
                .put("poses", JSONArray(poses.map { pose -> JSONObject().put("cycle", pose.cycle).put("phase", pose.phase)
                    .put("time", pose.time).put("progress", pose.progress).put("alpha", pose.alpha)
                    .put("screenScale", pose.screenScale).put("textureWidth", pose.textureWidth)
                    .put("textureHeight", pose.textureHeight) })).toString()) }
            instrumentation.sendStatus(2, Bundle().apply { putString("frameProbe", "${samples.size} frames; ${file.name}") })
        } finally {
            main { dialogs().asReversed().forEach(Dialog::dismiss); activity.finish(); AgendaPage.discardPrewarm() }
            worker.quitSafely(); worker.join(3000)
            AppCore.agendaTasks.delete(id)
            backgroundIds.forEach(AppCore.agendaTasks::delete)
            main { saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) } }
        }
    }

    private fun field(value: Any, name: String) = value.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(value)
    private fun taskEntry(root: View, title: String): View? {
        val label = descendants(root).filterIsInstance<TextView>().firstOrNull { it.text.toString() == title } ?: return null
        for (group in generateSequence(label.parent as? ViewGroup) { it.parent as? ViewGroup }) {
            for (index in 0 until group.childCount) group.getChildAt(index).let { child ->
                if (child.contentDescription == "编辑日程") return child
            }
        }
        return null
    }
    private fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup)
        (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
    private fun dialogs(): List<Dialog> {
        @Suppress("UNCHECKED_CAST") val refs = field(GlassDialog, "openDialogs") as List<WeakReference<Dialog>>
        return refs.mapNotNull { it.get()?.takeIf(Dialog::isShowing) }
    }
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun await(condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 10000
        while (SystemClock.uptimeMillis() < end) {
            var done = false; main { done = condition() }; if (done) return
            Thread.sleep(8)
        }
        fail("等待编辑日程窗口超时")
    }
}
