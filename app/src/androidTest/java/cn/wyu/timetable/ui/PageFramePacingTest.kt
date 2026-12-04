package cn.wyu.timetable.ui

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Choreographer
import android.view.FrameMetrics
import android.view.View
import android.view.ViewTreeObserver
import android.view.Window
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.MainActivity
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Collections
import cn.wyu.timetable.ui.dialog.DialogOriginMotion
import cn.wyu.timetable.ui.dialog.OriginMotionCurve

/** 不写账号、课程或偏好；分开记录入口附近与中段的真实页面姿态、系统帧耗时。 */
@RunWith(AndroidJUnit4::class)
class PageFramePacingTest {
    private data class Pose(val progress: Float, val alpha: Float, val width: Float, val height: Float, val closing: Boolean)
    private data class Frame(val vsync: Long, val poses: List<Pose>)
    private data class Timing(val vsync: Long, val intended: Long, val frame: FrameTiming, val layout: Long, val draw: Long, val gpu: Long)
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun recordTheEndpointFramesOfRealCachedPageTransitions() {
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val worker = HandlerThread("PageFrameProbe").apply { start() }
        val frames = mutableListOf<Frame>()
        val timings = Collections.synchronizedList(mutableListOf<Timing>())
        val refreshRate = activity.window.decorView.display?.refreshRate?.takeIf { it > 0f } ?: 60f
        val displayBudget = (1_000_000_000 / refreshRate).toLong()
        var vsync = 0L
        val clock = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                vsync = frameTimeNanos
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
        val callback = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            timings += Timing(metrics.getMetric(FrameMetrics.VSYNC_TIMESTAMP), metrics.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP),
                FrameTiming.from(metrics, displayBudget), metrics.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION),
                metrics.getMetric(FrameMetrics.DRAW_DURATION), metrics.getMetric(FrameMetrics.GPU_DURATION))
        }
        lateinit var transitions: PageTransitions
        lateinit var dock: BottomPillBar
        val listener = ViewTreeObserver.OnPreDrawListener {
            val entries = field(transitions, "entries") as Map<*, *>
            val poses = entries.values.filterNotNull().mapNotNull { entry ->
                val view = field(entry, "view") as View
                if (view.visibility != View.VISIBLE) null else {
                    val motion = field(entry, "motion") as DialogOriginMotion
                    val spring = field(motion, "spring") as OriginMotionCurve
                    val bounds = view.surfaceBounds()
                    Pose(spring.position[4], view.alpha, bounds.width(), bounds.height(), field(motion, "closing") as Boolean)
                }
            }
            frames += Frame(vsync, poses)
            true
        }
        fun settled(): Boolean {
            val entries = field(transitions, "entries") as Map<*, *>
            return entries.values.filterNotNull().none { (field(it, "motion") as DialogOriginMotion).isAnimating }
        }
        fun select(tab: BottomPillBar.Tab) {
            main { dock.onTab!!(tab) }
            await { settled() }
            Thread.sleep(100)
        }
        try {
            main {
                transitions = field(activity, "pageTransition") as PageTransitions
                dock = field(activity, "pill") as BottomPillBar
            }
            await { dock.width > 0 && settled() }
            listOf(BottomPillBar.Tab.AGENDA, BottomPillBar.Tab.SETTINGS, BottomPillBar.Tab.TIMETABLE).forEach(::select)
            main {
                activity.window.addOnFrameMetricsAvailableListener(callback, Handler(worker.looper))
                Choreographer.getInstance().postFrameCallback(clock)
                activity.window.decorView.viewTreeObserver.addOnPreDrawListener(listener)
            }
            repeat(3) {
                listOf(BottomPillBar.Tab.AGENDA, BottomPillBar.Tab.SETTINGS, BottomPillBar.Tab.TIMETABLE).forEach(::select)
            }
        } finally {
            main {
                activity.window.decorView.viewTreeObserver.removeOnPreDrawListener(listener)
                Choreographer.getInstance().removeFrameCallback(clock)
                activity.window.removeOnFrameMetricsAvailableListener(callback)
            }
            worker.quitSafely(); worker.join(3000)
            activity.runOnUiThread { activity.finish() }
        }
        assertTrue("必须采到真实转场", frames.any { it.poses.any { pose -> pose.progress in .01f.. .1f } })
        assertFalse("收起到不可见后不能继续绘制尾帧", frames.any { frame ->
            frame.poses.any { it.closing && it.alpha > 0f && it.alpha <= 1f / 255f }
        })
        val report = JSONObject().put("frames", JSONArray(frames.map { frame ->
            JSONObject().put("vsync", frame.vsync).put("poses", JSONArray(frame.poses.map { pose ->
                JSONObject().put("progress", pose.progress).put("alpha", pose.alpha).put("closing", pose.closing)
                    .put("width", pose.width).put("height", pose.height)
            }))
        })).put("refreshRate", refreshRate.toDouble()).put("summary", frameTimingSummary(timings.map { it.frame }))
            .put("timings", JSONArray(timings.map { timing ->
            JSONObject().put("vsync", timing.vsync).put("intended", timing.intended).put("total", timing.frame.total)
                .put("budget", timing.frame.budget).put("layout", timing.layout)
                .put("draw", timing.draw).put("gpu", timing.gpu)
        }))
        val file = java.io.File(instrumentation.targetContext.cacheDir, "page-frame-pacing.json")
        file.writeText(report.toString())
        instrumentation.sendStatus(2, Bundle().apply { putString("frameProbe", "${frames.size} frames; ${file.name}") })
    }

    private fun field(value: Any, name: String) = value.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(value)
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun await(condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 10000
        while (SystemClock.uptimeMillis() < end) {
            var done = false; main { done = condition() }; if (done) return
            Thread.sleep(10)
        }
        fail("等待页面动画超时")
    }
}
