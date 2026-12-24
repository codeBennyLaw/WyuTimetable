package cn.wyu.timetable.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.R
import cn.wyu.timetable.ui.academic.AcademicCardContent
import cn.wyu.timetable.ui.academic.AcademicCardView
import cn.wyu.timetable.ui.academic.DataValueText
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** 同一批文字的逐帧绘制成本，以及快速改值和移出窗口后的最终显示。 */
@RunWith(AndroidJUnit4::class)
class TextTransitionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private fun main(action: () -> Unit) = instrumentation.runOnMainSync(action)

    @Test fun textChangesDoNotAllocateFullViewAlphaLayers() {
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        val labels = mutableListOf<DataValueText>()
        lateinit var host: LinearLayout
        try {
            main {
                host = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    repeat(12) { index ->
                        addView(DataValueText(activity).apply {
                            text = "第 $index 周 · 待考 1 场"
                            setAppTextSize(14f)
                            gravity = Gravity.CENTER_VERTICAL
                            labels += this
                        }, LinearLayout.LayoutParams(-1, Glass.dp(activity, 30)))
                    }
                }
                activity.addContentView(host, ViewGroup.LayoutParams(Glass.dp(activity, 300), -2))
            }
            waitFor { labels.all { it.width > 0 && it.layout != null } }
            main { labels.forEachIndexed { index, label -> label.show("第 $index 周 · 已出成绩 6 门", label.text, duration = 20_000) } }
            waitFor { labels.all { field(it, "outgoing").let { rows -> (rows as List<*>).isNotEmpty() } } }
            Thread.sleep(100)
            val bitmap = Bitmap.createBitmap(labels[0].width, labels[0].height, Bitmap.Config.ARGB_8888)
            class MeasuringCanvas : Canvas(bitmap) {
                var alphaLayers = 0
                override fun saveLayerAlpha(left: Float, top: Float, right: Float, bottom: Float, alpha: Int): Int {
                    alphaLayers++
                    return super.saveLayerAlpha(left, top, right, bottom, alpha)
                }
            }
            val canvas = MeasuringCanvas()
            val times = mutableListOf<Double>()
            try {
                main {
                    repeat(12) { sample ->
                        android.os.Trace.beginSection("532:text-transition-draw")
                        val start = System.nanoTime()
                        repeat(10) { labels.forEach { it.draw(canvas) } }
                        val time = (System.nanoTime() - start) / 1e6
                        android.os.Trace.endSection()
                        if (sample >= 2) times += time
                    }
                }
                instrumentation.sendStatus(2, Bundle().apply {
                    putString("textDraw120", "meanMs=${times.average()},p50Ms=${times.sorted()[4]},maxMs=${times.maxOrNull()}")
                    putInt("textAlphaLayers1440", canvas.alphaLayers)
                })
                if (InstrumentationRegistry.getArguments().getString("recordBaseline") != "true") {
                    assertEquals("文字过渡不应逐帧建立整控件透明图层", 0, canvas.alphaLayers)
                }
            } finally { bitmap.recycle() }
            main {
                repeat(10) { value -> labels.forEach { it.show("快速变化 $value", it.text) } }
            }
            waitFor { labels.none { it.isTransitioning } }
            main {
                labels.forEach { assertEquals("快速变化 9", it.text.toString()) }
                labels.forEach { it.show("最终值", it.text) }
                (host.parent as ViewGroup).removeView(host)
                labels.forEach { assertFalse(it.isTransitioning); assertEquals("最终值", it.text.toString()) }
            }
        } finally { main { activity.finish() } }
    }

    @Test fun changesBoundBeforeAttachAnimateWithoutReplayingAfterALateAttach() {
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        lateinit var label: DataValueText
        var intermediate = false
        val trace = ViewTreeObserver.OnDrawListener {
            intermediate = intermediate || label.isTransitioning && (field(label, "outgoing") as List<*>).isNotEmpty()
        }
        try {
            main {
                label = DataValueText(activity).apply {
                    setAppTextSize(16f)
                    show("已结束 · 12 门", "已结束 · 6 门", duration = 400)
                }
                activity.addContentView(label, ViewGroup.LayoutParams(Glass.dp(activity, 300), Glass.dp(activity, 48)))
                label.viewTreeObserver.addOnDrawListener(trace)
            }
            waitFor { !label.isTransitioning }
            main {
                assertTrue("先绑定后挂载也有文字交叠帧", intermediate)
                label.viewTreeObserver.removeOnDrawListener(trace)
                (label.parent as ViewGroup).removeView(label)
                label.show("最终值", label.text, duration = 80)
            }
            waitFor { !label.isTransitioning }
            main { activity.addContentView(label, ViewGroup.LayoutParams(-1, Glass.dp(activity, 48))) }
            waitFor { label.isShown && label.width > 0 }
            main {
                assertFalse("离屏期间结束的变化不在重新挂载时补播", label.isTransitioning)
                assertTrue((field(label, "outgoing") as List<*>).isEmpty())
                assertEquals("最终值", label.text.toString())
            }
        } finally { main { activity.finish() } }
    }

    @Test fun examCardStateAndFieldLabelsCrossfadeWithTheirValues() {
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        lateinit var card: AcademicCardView
        fun labels(view: View): List<DataValueText> =
            listOfNotNull(view as? DataValueText) + if (view is ViewGroup)
                (0 until view.childCount).flatMap { labels(view.getChildAt(it)) } else emptyList()
        val changed = mutableSetOf<String>()
        val trace = ViewTreeObserver.OnDrawListener {
            labels(card).filter { it.isTransitioning && (field(it, "outgoing") as List<*>).isNotEmpty() }
                .forEach { changed += it.text.toString() }
        }
        val before = AcademicCardContent("软件工程", "待考", "2 天", "距离考试",
            R.color.accent, listOf("时间" to "12月24日", "考场" to "北主楼201"), "", tags = listOf("重修"))
        val after = before.copy(badge = "已出成绩", hero = "85", heroCaption = "总评成绩",
            fields = listOf("绩点" to "3.5", "学分" to "2"), tags = listOf("缓考"))
        try {
            main {
                val source = FrameLayout(activity)
                card = AcademicCardView(activity, source) {}
                card.bind(before, 1f, false, false)
                source.addView(card, ViewGroup.LayoutParams(Glass.dp(activity, 300), -2))
                activity.addContentView(source, ViewGroup.LayoutParams(-1, -1))
            }
            waitFor { card.width > 0 }
            main {
                card.viewTreeObserver.addOnDrawListener(trace)
                card.bind(after, 1f, false, false, before)
            }
            waitFor { labels(card).none { it.isTransitioning } }
            main {
                card.viewTreeObserver.removeOnDrawListener(trace)
                assertTrue("状态、标签、字段名与数值共同过渡：$changed",
                    changed.containsAll(listOf("已出成绩", "85", "总评成绩", "绩点", "学分", "缓考")))
            }
        } finally { main { activity.finish() } }
    }

    private fun field(value: Any, name: String): Any = value.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(value)!!
    private fun waitFor(test: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            var done = false
            main { done = test() }
            if (done) return
            Thread.sleep(20)
        }
        fail("等待文字布局或过渡结束超时")
    }
}
