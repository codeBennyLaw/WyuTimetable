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

/** 从真实日程编辑入口反复开合，保留每一帧的 UI / GPU 数据，供同环境前后对比。 */
@RunWith(AndroidJUnit4::class)
class AgendaEditorFramePacingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun recordOpeningAndClosingTheExistingAgendaEditor() {
        val date = LocalDate.now(ZoneId.of("Asia/Shanghai"))
        val saved = listOf("examCheckedDate", "scheduleCheckedDate", "themeMode", "appFontPercent", "agendaTags")
            .associateWith { AppCore.prefs.getString(it) }
        val task = ManualAgenda(title = "编辑转场验收", date = date.toString(), startTime = "23:45", endTime = "23:59",
            location = "转场测试地点", tags = listOf("课程", "实验"))
        val id = AppCore.agendaTasks.save(task)
        main {
            listOf("examCheckedDate", "scheduleCheckedDate").forEach { AppCore.prefs.putString(it, date.toString()) }
            AppCore.prefs.themeMode = "light"
            AppCore.prefs.appFontPercent = 100
        }
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        val worker = HandlerThread("AgendaEditorFrames").apply { start() }
        val samples = Collections.synchronizedList(mutableListOf<JSONObject>())
        try {
            main { (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.AGENDA) }
            await { (field(activity, "agendaPage") as? AgendaPage)?.width?.let { it > 0 } == true }
            main { (field(activity, "agendaPage") as AgendaPage).refresh() }
            await { descendants(activity.window.decorView).any { it.contentDescription == "编辑日程" && it.isShown } }
            Thread.sleep(800)
            repeat(6) { cycle ->
                var phase = "展开"
                val listener = Window.OnFrameMetricsAvailableListener { _, frame, dropped ->
                    samples += JSONObject().put("cycle", cycle).put("phase", phase).put("droppedReports", dropped)
                        .put("vsync", frame.getMetric(FrameMetrics.VSYNC_TIMESTAMP))
                        .put("total", frame.getMetric(FrameMetrics.TOTAL_DURATION))
                        .put("layout", frame.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION))
                        .put("draw", frame.getMetric(FrameMetrics.DRAW_DURATION))
                        .put("gpu", frame.getMetric(FrameMetrics.GPU_DURATION))
                }
                main { descendants(activity.window.decorView).first { it.contentDescription == "编辑日程" && it.isShown }.performClick() }
                await { dialogs().isNotEmpty() }
                lateinit var dialog: Dialog
                main { dialog = dialogs().last(); dialog.window!!.addOnFrameMetricsAvailableListener(listener, Handler(worker.looper)) }
                Thread.sleep(650)
                main {
                    val edits = descendants(dialog.window!!.decorView).filterIsInstance<EditText>()
                    assertTrue("编辑内容不能在转场中丢失", edits.any { it.text.toString() == task.title })
                    assertTrue(edits.any { it.text.toString() == task.location })
                    phase = "收回"
                    descendants(dialog.window!!.decorView).filterIsInstance<TextView>().single { it.text == "取消" }.performClick()
                }
                await { !dialog.isShowing }
                main { dialog.window!!.removeOnFrameMetricsAvailableListener(listener) }
                Thread.sleep(150)
            }
            assertTrue("必须记录实际编辑窗口帧", samples.size > 20)
            val file = java.io.File(instrumentation.targetContext.cacheDir, "agenda-editor-frames.json")
            synchronized(samples) { file.writeText(JSONObject().put("frames", JSONArray(samples)).toString()) }
            instrumentation.sendStatus(2, Bundle().apply { putString("frameProbe", "${samples.size} frames; ${file.name}") })
        } finally {
            main { dialogs().asReversed().forEach(Dialog::dismiss); activity.finish(); AgendaPage.discardPrewarm() }
            worker.quitSafely(); worker.join(3000)
            AppCore.agendaTasks.delete(id)
            main { saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) } }
        }
    }

    private fun field(value: Any, name: String) = value.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(value)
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
